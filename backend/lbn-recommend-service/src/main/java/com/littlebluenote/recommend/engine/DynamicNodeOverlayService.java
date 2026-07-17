package com.littlebluenote.recommend.engine;

import com.littlebluenote.common.Constants;
import com.littlebluenote.common.Result;
import com.littlebluenote.common.dto.AuthorInteractionDTO;
import com.littlebluenote.common.dto.InteractionProfileDTO;
import com.littlebluenote.common.dto.UserDTO;
import com.littlebluenote.recommend.client.PostClient;
import com.littlebluenote.recommend.client.UserClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Online, rebuildable recommendation layer for users that are not part of the
 * immutable MLHR model and for fresh behavior on existing model users.
 */
@Service
public class DynamicNodeOverlayService {

    private static final Logger log = LoggerFactory.getLogger(DynamicNodeOverlayService.class);
    private static final long LOCAL_TTL_MS = 10_000;
    private static final long CATALOG_TTL_MS = 30_000;
    private static final int MAX_SEMANTIC_NEIGHBORS = 30;

    private final UserClient userClient;
    private final PostClient postClient;
    private final StringRedisTemplate redis;
    private final MlhrModel model;
    private final Map<Integer, CachedOverlay> local = new ConcurrentHashMap<>();

    private volatile CandidateCatalog candidateCatalog;

    public DynamicNodeOverlayService(UserClient userClient, PostClient postClient,
                                     StringRedisTemplate redis, MlhrModel model) {
        this.userClient = userClient;
        this.postClient = postClient;
        this.redis = redis;
        this.model = model;
    }

    public Overlay overlayFor(int userId) {
        long now = System.currentTimeMillis();
        CachedOverlay cached = local.get(userId);
        if (cached != null && cached.expiresAt() > now) return cached.overlay();

        CandidateCatalog catalog = candidates();
        UserDTO current = catalog.byId().get(userId);
        if (current == null) current = fetchUser(userId);
        InteractionProfileDTO profile = interactionProfile(userId);
        Set<Integer> following = following(userId);
        String fingerprint = fingerprint(userId, current, catalog, profile, following);

        Overlay overlay = readIfCurrent(userId, fingerprint, current, catalog, profile, following);
        if (overlay == null) {
            overlay = build(current, catalog, profile, following);
            write(userId, fingerprint, overlay);
        }
        local.put(userId, new CachedOverlay(overlay, now + LOCAL_TTL_MS));
        return overlay;
    }

    public void invalidateUser(long userId) {
        local.remove((int) userId);
        try {
            redis.delete(overlayKeys(userId));
        } catch (Exception exception) {
            log.debug("Unable to delete overlay cache for user {}", userId, exception);
        }
    }

    public void invalidateCandidateCatalog() {
        candidateCatalog = null;
        local.clear();
    }

    private Overlay build(UserDTO current, CandidateCatalog catalog,
                          InteractionProfileDTO profile, Set<Integer> following) {
        int userId = current == null || current.getId() == null ? -1 : current.getId().intValue();
        Set<String> selectedInterests = interests(current);

        List<Map.Entry<Integer, Double>> semanticEntries = new ArrayList<>();
        if (!selectedInterests.isEmpty()) {
            for (UserDTO candidate : catalog.users()) {
                if (candidate.getId() == null || candidate.getId().intValue() == userId) continue;
                double similarity = jaccard(selectedInterests, interests(candidate));
                if (similarity > 0) {
                    if (model.hasUser(userId) && !model.hasUser(candidate.getId().intValue())) {
                        similarity *= 0.35;
                    }
                    semanticEntries.add(Map.entry(candidate.getId().intValue(), similarity));
                }
            }
        }
        semanticEntries.sort(Map.Entry.<Integer, Double>comparingByValue().reversed()
                .thenComparing(Map.Entry::getKey));
        Map<Integer, Double> semantic = new LinkedHashMap<>();
        semanticEntries.stream().limit(MAX_SEMANTIC_NEIGHBORS)
                .forEach(entry -> semantic.put(entry.getKey(), entry.getValue()));

        Map<Integer, AuthorInteractionDTO> evidence = new LinkedHashMap<>();
        Map<Integer, Double> rawBehavior = new LinkedHashMap<>();
        for (AuthorInteractionDTO item : safeAuthors(profile)) {
            if (item.authorId() == null || item.authorId().intValue() == userId) continue;
            evidence.put(item.authorId().intValue(), item);
            int authorId = item.authorId().intValue();
            double strength = behaviorStrength(item);
            rawBehavior.merge(authorId, strength, Double::sum);
            propagateBehavior(rawBehavior, model.struct(authorId), strength * model.alpha, userId);
            propagateBehavior(rawBehavior, model.sem(authorId), strength * model.beta, userId);
            propagateBehavior(rawBehavior, model.cross(authorId), strength * model.gamma, userId);
        }

        Map<Integer, Double> behavior = normalize(rawBehavior);
        Map<String, Double> fields = normalizeStrings(
                profile == null || profile.fieldWeights() == null ? Map.of() : profile.fieldWeights());
        Set<Integer> safeFollowing = new LinkedHashSet<>();
        for (Integer followedId : following) {
            if (followedId != null && followedId != userId) safeFollowing.add(followedId);
        }

        return new Overlay(
                Map.copyOf(semantic),
                Map.copyOf(behavior),
                Map.copyOf(fields),
                Set.copyOf(safeFollowing),
                Map.copyOf(evidence),
                catalog.byId().keySet(),
                profile == null ? 0 : Math.max(0, profile.interactionCount()),
                Set.copyOf(selectedInterests));
    }

    private Overlay readIfCurrent(int userId, String fingerprint, UserDTO current,
                                  CandidateCatalog catalog, InteractionProfileDTO profile,
                                  Set<Integer> following) {
        try {
            Object stored = redis.opsForHash().get(metaKey(userId), "fingerprint");
            if (!Objects.equals(fingerprint, String.valueOf(stored))) return null;

            Map<Integer, Double> semantic = readZSet(semanticKey(userId));
            Map<Integer, Double> behavior = readZSet(behaviorKey(userId));
            Map<String, Double> fields = readHash(fieldsKey(userId));
            Set<Integer> storedFollowing = readIntegerSet(followingKey(userId));
            if (storedFollowing.isEmpty() && !following.isEmpty()) storedFollowing = following;

            Map<Integer, AuthorInteractionDTO> evidence = new LinkedHashMap<>();
            for (AuthorInteractionDTO item : safeAuthors(profile)) {
                if (item.authorId() != null) evidence.put(item.authorId().intValue(), item);
            }
            return new Overlay(
                    Map.copyOf(semantic),
                    Map.copyOf(behavior),
                    Map.copyOf(fields),
                    Set.copyOf(storedFollowing),
                    Map.copyOf(evidence),
                    catalog.byId().keySet(),
                    profile == null ? 0 : Math.max(0, profile.interactionCount()),
                    interests(current));
        } catch (Exception exception) {
            log.debug("Unable to read overlay cache for user {}", userId, exception);
            return null;
        }
    }

    private void write(int userId, String fingerprint, Overlay overlay) {
        try {
            redis.delete(overlayKeys(userId));
            overlay.semantic().forEach((id, score) ->
                    redis.opsForZSet().add(semanticKey(userId), String.valueOf(id), score));
            overlay.behavior().forEach((id, score) ->
                    redis.opsForZSet().add(behaviorKey(userId), String.valueOf(id), score));
            overlay.fields().forEach((field, score) ->
                    redis.opsForHash().put(fieldsKey(userId), field, String.valueOf(score)));
            if (!overlay.following().isEmpty()) {
                redis.opsForSet().add(followingKey(userId),
                        overlay.following().stream().map(String::valueOf).toArray(String[]::new));
            }
            if (!overlay.semantic().isEmpty()) {
                // Jaccard is symmetric; this set records the user's current bidirectional
                // semantic neighborhood for inspection and clean rebuilds.
                redis.opsForSet().add(reverseKey(userId),
                        overlay.semantic().keySet().stream().map(String::valueOf).toArray(String[]::new));
            }
            redis.opsForHash().putAll(metaKey(userId), Map.of(
                    "fingerprint", fingerprint,
                    "interactionCount", String.valueOf(overlay.interactionCount()),
                    "updatedAt", LocalDateTime.now().toString()));
        } catch (Exception exception) {
            log.debug("Unable to persist overlay cache for user {}", userId, exception);
        }
    }

    private synchronized CandidateCatalog candidates() {
        long now = System.currentTimeMillis();
        CandidateCatalog cached = candidateCatalog;
        if (cached != null && cached.expiresAt() > now) return cached;
        try {
            Result<List<UserDTO>> result = userClient.recommendationCandidates();
            if (result != null && result.getData() != null) {
                List<UserDTO> users = result.getData().stream()
                        .filter(user -> user != null && user.getId() != null)
                        .sorted(Comparator.comparingLong(UserDTO::getId))
                        .toList();
                Map<Integer, UserDTO> byId = new LinkedHashMap<>();
                for (UserDTO user : users) byId.put(user.getId().intValue(), user);
                candidateCatalog = new CandidateCatalog(
                        users,
                        Map.copyOf(byId),
                        catalogFingerprint(users),
                        now + CATALOG_TTL_MS);
                return candidateCatalog;
            }
        } catch (Exception exception) {
            log.debug("Unable to refresh recommendation candidate catalog", exception);
        }
        if (cached != null) return cached;
        return new CandidateCatalog(List.of(), Map.of(), "empty", now + LOCAL_TTL_MS);
    }

    private UserDTO fetchUser(int userId) {
        try {
            Result<List<UserDTO>> result = userClient.batch(String.valueOf(userId));
            if (result != null && result.getData() != null && !result.getData().isEmpty()) {
                return result.getData().get(0);
            }
        } catch (Exception exception) {
            log.debug("Unable to load user {} for overlay", userId, exception);
        }
        return null;
    }

    private InteractionProfileDTO interactionProfile(int userId) {
        try {
            Result<InteractionProfileDTO> result = postClient.interactionProfile((long) userId);
            if (result != null && result.getData() != null) return result.getData();
        } catch (Exception exception) {
            log.debug("Unable to load interaction profile for user {}", userId, exception);
        }
        return new InteractionProfileDTO(0, List.of(), Map.of(), null);
    }

    private Set<Integer> following(int userId) {
        try {
            Result<List<Long>> result = userClient.following((long) userId);
            if (result != null && result.getData() != null) {
                Set<Integer> ids = new LinkedHashSet<>();
                for (Long id : result.getData()) if (id != null) ids.add(id.intValue());
                return ids;
            }
        } catch (Exception exception) {
            log.debug("Unable to load following relations for user {}", userId, exception);
        }
        return Set.of();
    }

    private String fingerprint(int userId, UserDTO current, CandidateCatalog catalog,
                               InteractionProfileDTO profile, Set<Integer> following) {
        StringBuilder value = new StringBuilder()
                .append(userId).append('|')
                .append(catalog.fingerprint()).append('|')
                .append(new java.util.TreeSet<>(interests(current))).append('|')
                .append(profile == null ? 0 : profile.interactionCount()).append('|')
                .append(profile == null ? null : profile.latestInteractionAt()).append('|');
        for (AuthorInteractionDTO item : safeAuthors(profile)) {
            value.append(item.authorId()).append(':')
                    .append(item.likeCount()).append(':')
                    .append(item.favoriteCount()).append(':')
                    .append(item.latestInteractionAt()).append(';');
        }
        value.append('|').append(new TreeMap<>(
                profile == null || profile.fieldWeights() == null ? Map.of() : profile.fieldWeights()));
        value.append('|').append(new java.util.TreeSet<>(following));
        return sha256(value.toString());
    }

    private String catalogFingerprint(List<UserDTO> users) {
        StringBuilder value = new StringBuilder();
        for (UserDTO user : users) {
            value.append(user.getId()).append(':')
                    .append(new java.util.TreeSet<>(interests(user))).append(';');
        }
        return sha256(value.toString());
    }

    static double jaccard(Set<String> left, Set<String> right) {
        if (left == null || right == null || left.isEmpty() || right.isEmpty()) return 0;
        Set<String> intersection = new HashSet<>(left);
        intersection.retainAll(right);
        Set<String> union = new HashSet<>(left);
        union.addAll(right);
        return union.isEmpty() ? 0 : intersection.size() / (double) union.size();
    }

    static double behaviorStrength(AuthorInteractionDTO evidence) {
        double weighted = evidence.likeCount() + 2.0 * evidence.favoriteCount();
        long ageDays = evidence.latestInteractionAt() == null
                ? 30
                : Math.max(0, ChronoUnit.DAYS.between(evidence.latestInteractionAt(), LocalDateTime.now()));
        double recency = Math.exp(-ageDays / 45.0);
        return Math.log1p(weighted) * (0.75 + 0.25 * recency);
    }

    private void propagateBehavior(Map<Integer, Double> behavior,
                                   List<MlhrModel.Signal> signals,
                                   double weightedStrength,
                                   int userId) {
        for (MlhrModel.Signal signal : signals) {
            if (signal.id == userId) continue;
            behavior.merge(signal.id, 0.35 * weightedStrength * signal.score, Double::sum);
        }
    }

    public static double explorationRatio(int interactionCount) {
        if (interactionCount <= 0) return 0.30;
        if (interactionCount < 5) return 0.20;
        return 0.10;
    }

    private Map<Integer, Double> normalize(Map<Integer, Double> raw) {
        double max = raw.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        if (max <= 0) return Map.of();
        Map<Integer, Double> normalized = new LinkedHashMap<>();
        raw.forEach((key, value) -> normalized.put(key, Math.max(0, value / max)));
        return normalized;
    }

    private Map<String, Double> normalizeStrings(Map<String, Double> raw) {
        double max = raw.values().stream().filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue).max().orElse(0);
        if (max <= 0) return Map.of();
        Map<String, Double> normalized = new LinkedHashMap<>();
        raw.forEach((key, value) -> {
            if (key != null && value != null) normalized.put(key, Math.max(0, value / max));
        });
        return normalized;
    }

    private Set<String> interests(UserDTO user) {
        if (user == null || user.getInterests() == null) return Set.of();
        return user.getInterests().stream()
                .filter(Objects::nonNull)
                .map(String::strip)
                .filter(value -> !value.isBlank())
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
    }

    private List<AuthorInteractionDTO> safeAuthors(InteractionProfileDTO profile) {
        return profile == null || profile.authors() == null ? List.of() : profile.authors();
    }

    private Map<Integer, Double> readZSet(String key) {
        Set<ZSetOperations.TypedTuple<String>> tuples =
                redis.opsForZSet().reverseRangeWithScores(key, 0, -1);
        if (tuples == null || tuples.isEmpty()) return Map.of();
        Map<Integer, Double> values = new LinkedHashMap<>();
        for (ZSetOperations.TypedTuple<String> tuple : tuples) {
            if (tuple.getValue() == null || tuple.getScore() == null) continue;
            try {
                values.put(Integer.valueOf(tuple.getValue()), tuple.getScore());
            } catch (NumberFormatException ignore) {
            }
        }
        return values;
    }

    private Map<String, Double> readHash(String key) {
        Map<Object, Object> entries = redis.opsForHash().entries(key);
        if (entries == null || entries.isEmpty()) return Map.of();
        Map<String, Double> values = new LinkedHashMap<>();
        entries.forEach((field, score) -> {
            try {
                values.put(String.valueOf(field), Double.parseDouble(String.valueOf(score)));
            } catch (NumberFormatException ignore) {
            }
        });
        return values;
    }

    private Set<Integer> readIntegerSet(String key) {
        Set<String> entries = redis.opsForSet().members(key);
        if (entries == null || entries.isEmpty()) return Set.of();
        Set<Integer> values = new LinkedHashSet<>();
        for (String entry : entries) {
            try {
                values.add(Integer.valueOf(entry));
            } catch (NumberFormatException ignore) {
            }
        }
        return values;
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (Exception exception) {
            return Integer.toHexString(value.hashCode());
        }
    }

    private Collection<String> overlayKeys(long userId) {
        return List.of(
                semanticKey(userId),
                behaviorKey(userId),
                fieldsKey(userId),
                followingKey(userId),
                reverseKey(userId),
                metaKey(userId));
    }

    private String semanticKey(long userId) {
        return Constants.REDIS_OVERLAY_PREFIX + "semantic:" + userId;
    }

    private String behaviorKey(long userId) {
        return Constants.REDIS_OVERLAY_PREFIX + "behavior:" + userId;
    }

    private String fieldsKey(long userId) {
        return Constants.REDIS_OVERLAY_PREFIX + "fields:" + userId;
    }

    private String followingKey(long userId) {
        return Constants.REDIS_OVERLAY_PREFIX + "following:" + userId;
    }

    private String reverseKey(long userId) {
        return Constants.REDIS_OVERLAY_PREFIX + "reverse:" + userId;
    }

    private String metaKey(long userId) {
        return Constants.REDIS_OVERLAY_PREFIX + "meta:" + userId;
    }

    public record Overlay(
            Map<Integer, Double> semantic,
            Map<Integer, Double> behavior,
            Map<String, Double> fields,
            Set<Integer> following,
            Map<Integer, AuthorInteractionDTO> evidence,
            Set<Integer> candidateIds,
            int interactionCount,
            Set<String> selectedInterests
    ) {
        public static Overlay empty() {
            return new Overlay(Map.of(), Map.of(), Map.of(), Set.of(), Map.of(), Set.of(), 0, Set.of());
        }
    }

    private record CachedOverlay(Overlay overlay, long expiresAt) {
    }

    private record CandidateCatalog(
            List<UserDTO> users,
            Map<Integer, UserDTO> byId,
            String fingerprint,
            long expiresAt
    ) {
    }
}
