package com.littlebluenote.recommend.engine;

import com.littlebluenote.common.Constants;
import com.littlebluenote.common.dto.AuthorInteractionDTO;
import com.littlebluenote.common.dto.PostDTO;
import com.littlebluenote.common.dto.UserDTO;
import com.littlebluenote.recommend.client.PostClient;
import com.littlebluenote.recommend.client.UserClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Runtime scorer for the immutable MLHR model plus a rebuildable online overlay.
 */
@Service
public class RecommendEngine {

    private static final double SEMANTIC_OVERLAY_WEIGHT = 0.30;
    private static final double BEHAVIOR_OVERLAY_WEIGHT = 0.45;
    private static final double FOLLOWING_OVERLAY_WEIGHT = 0.35;

    private final MlhrModel model;
    private final PostClient postClient;
    private final UserClient userClient;
    private final StringRedisTemplate redis;
    private final DynamicNodeOverlayService overlayService;

    private volatile List<PostDTO> postSnapshot = List.of();
    private volatile long snapshotAt = 0;
    private final Map<Integer, UserDTO> userCache = new ConcurrentHashMap<>();

    public RecommendEngine(MlhrModel model, PostClient postClient,
                           UserClient userClient, StringRedisTemplate redis,
                           DynamicNodeOverlayService overlayService) {
        this.model = model;
        this.postClient = postClient;
        this.userClient = userClient;
        this.redis = redis;
        this.overlayService = overlayService;
    }

    private synchronized List<PostDTO> posts() {
        long now = System.currentTimeMillis();
        if (now - snapshotAt > 30_000 || postSnapshot.isEmpty()) {
            try {
                var result = postClient.all();
                if (result != null && result.getData() != null) {
                    postSnapshot = result.getData();
                    snapshotAt = now;
                }
            } catch (Exception ignore) {
            }
        }
        return postSnapshot;
    }

    public void invalidateSnapshot() {
        snapshotAt = 0;
    }

    public void invalidateUser(long userId) {
        userCache.remove((int) userId);
    }

    private UserDTO user(int id) {
        UserDTO user = userCache.get(id);
        if (user != null) return user;
        hydrate(List.of(id));
        return userCache.get(id);
    }

    private void hydrate(Collection<Integer> ids) {
        List<Integer> missing = ids.stream()
                .filter(Objects::nonNull)
                .filter(id -> !userCache.containsKey(id))
                .distinct()
                .toList();
        if (missing.isEmpty()) return;
        try {
            String csv = missing.stream().map(String::valueOf).collect(Collectors.joining(","));
            var result = userClient.batch(csv);
            if (result != null && result.getData() != null) {
                for (UserDTO item : result.getData()) {
                    if (item != null && item.getId() != null) {
                        userCache.put(item.getId().intValue(), item);
                    }
                }
            }
        } catch (Exception ignore) {
        }
    }

    /**
     * Value layout: 0 final, 1 base structural, 2 base semantic, 3 base cross,
     * 4 dynamic semantic, 5 dynamic behavior, 6 dynamic following.
     */
    public Map<Integer, double[]> affinity(int userId) {
        return affinity(userId, overlayService.overlayFor(userId));
    }

    private Map<Integer, double[]> affinity(int userId,
                                            DynamicNodeOverlayService.Overlay overlay) {
        Map<Integer, double[]> scores = new HashMap<>();
        for (MlhrModel.Signal signal : model.struct(userId)) {
            scores.computeIfAbsent(signal.id, ignored -> new double[7])[1] += signal.score;
        }
        for (MlhrModel.Signal signal : model.sem(userId)) {
            scores.computeIfAbsent(signal.id, ignored -> new double[7])[2] += signal.score;
        }
        for (MlhrModel.Signal signal : model.cross(userId)) {
            scores.computeIfAbsent(signal.id, ignored -> new double[7])[3] += signal.score;
        }
        overlay.semantic().forEach((authorId, score) ->
                scores.computeIfAbsent(authorId, ignored -> new double[7])[4] = score);
        overlay.behavior().forEach((authorId, score) ->
                scores.computeIfAbsent(authorId, ignored -> new double[7])[5] = score);
        overlay.following().forEach(authorId ->
                scores.computeIfAbsent(authorId, ignored -> new double[7])[6] = 1.0);

        Map<Object, Object> crossBoosts = Map.of();
        try {
            Map<Object, Object> values = redis.opsForHash().entries(Constants.REDIS_CROSS_BOOST);
            if (values != null) crossBoosts = values;
        } catch (Exception ignore) {
        }

        for (Map.Entry<Integer, double[]> entry : scores.entrySet()) {
            double[] value = entry.getValue();
            double fused = model.alpha * value[1]
                    + model.beta * value[2]
                    + model.gamma * value[3]
                    + SEMANTIC_OVERLAY_WEIGHT * value[4]
                    + BEHAVIOR_OVERLAY_WEIGHT * value[5]
                    + FOLLOWING_OVERLAY_WEIGHT * value[6];
            Object boost = crossBoosts.get(String.valueOf(entry.getKey()));
            if (boost != null) {
                double delta = safeDouble(boost);
                fused += model.modulationSc * delta
                        * (value[3] > 0 ? (1 + model.modulationLb) : 1);
            }
            value[0] = fused;
        }
        scores.remove(userId);
        return scores;
    }

    public Map<String, Object> feed(int userId, int requestedPage, int requestedSize) {
        int page = Math.max(1, requestedPage);
        int size = Math.min(50, Math.max(1, requestedSize));
        String version = recommendationVersion();
        DynamicNodeOverlayService.Overlay overlay = overlayService.overlayFor(userId);
        Map<Integer, double[]> affinity = affinity(userId, overlay);
        List<PostDTO> all = posts();
        long maxPostId = maxPostId(all);

        List<ScoredPost> ranked = new ArrayList<>();
        for (PostDTO post : all) {
            if (post == null || post.getId() == null || post.getAuthorId() == null) continue;
            int authorId = post.getAuthorId().intValue();
            if (authorId == userId) continue;
            double[] components = affinity.get(authorId);
            double base = components == null ? 0 : components[0];
            double selectedPreference = overlay.selectedInterests().contains(post.getField()) ? 1.0 : 0.0;
            double learnedPreference = overlay.fields().getOrDefault(post.getField(), 0.0);
            double fieldPreference = Math.max(selectedPreference, learnedPreference);
            double freshness = Math.min(0.12, post.getId() / (double) (maxPostId + 1) * 0.12);
            double score = base + 0.18 * fieldPreference + 0.06 * engagement(post) + freshness;
            RecommendationSource source = sourceForPost(
                    authorId, components, overlay, selectedPreference, learnedPreference);
            ranked.add(new ScoredPost(post, score,
                    reasonForPost(authorId, components, overlay, source), source));
        }
        ranked.sort(Comparator.comparingDouble(ScoredPost::score).reversed()
                .thenComparing(item -> item.post().getId(), Comparator.reverseOrder()));

        double explorationRatio =
                DynamicNodeOverlayService.explorationRatio(overlay.interactionCount());
        long seed = Objects.hash(userId, LocalDate.now(ZoneOffset.UTC), version, size);
        List<ScoredPost> mixed = mixPosts(ranked, explorationRatio, size, seed);

        int from = (page - 1) * size;
        int to = Math.min(from + size, mixed.size());
        List<ScoredPost> pageItems = from >= mixed.size() ? List.of() : mixed.subList(from, to);
        hydrate(pageItems.stream().map(item -> item.post().getAuthorId().intValue()).toList());

        List<Map<String, Object>> records = pageItems.stream().map(this::present).toList();
        try {
            String cacheKey = Constants.REDIS_REC_PREFIX + userId + ":" + version + ":" + page + ":" + size;
            redis.opsForValue().set(cacheKey, pageItems.stream()
                    .map(item -> String.valueOf(item.post().getId()))
                    .collect(Collectors.joining(",")));
        } catch (Exception ignore) {
        }

        Map<String, Object> output = new LinkedHashMap<>();
        output.put("total", mixed.size());
        output.put("records", records);
        output.put("explorationRatio", explorationRatio);
        output.put("weights", Map.of(
                "alpha", model.alpha,
                "beta", model.beta,
                "gamma", model.gamma,
                "semanticOverlay", SEMANTIC_OVERLAY_WEIGHT,
                "behaviorOverlay", BEHAVIOR_OVERLAY_WEIGHT,
                "followingOverlay", FOLLOWING_OVERLAY_WEIGHT,
                "modulationSc", model.modulationSc));
        return output;
    }

    public Map<String, Object> search(int userId, String query, int requestedPage, int requestedSize) {
        int page = Math.max(1, requestedPage);
        int size = Math.min(50, Math.max(1, requestedSize));
        String normalizedQuery = query == null ? "" : query.toLowerCase().trim();
        List<String> tokens = java.util.Arrays.stream(normalizedQuery.split("\\W+"))
                .filter(token -> token.length() >= 2)
                .toList();
        DynamicNodeOverlayService.Overlay overlay = overlayService.overlayFor(userId);
        Map<Integer, double[]> affinity = affinity(userId, overlay);
        List<PostDTO> all = posts();
        hydrate(all.stream()
                .filter(Objects::nonNull)
                .map(PostDTO::getAuthorId)
                .filter(Objects::nonNull)
                .map(Long::intValue)
                .distinct()
                .toList());

        List<ScoredPost> scored = new ArrayList<>();
        for (PostDTO post : all) {
            if (post == null || post.getAuthorId() == null) continue;
            UserDTO author = userCache.get(post.getAuthorId().intValue());
            String haystack = (safe(post.getContent()) + " " + safe(post.getField()) + " "
                    + safe(post.getTags()) + " "
                    + (author == null ? "" : safe(author.getDisplayName()) + " "
                    + safe(author.getPosition()) + " "
                    + String.join(" ", author.getInterests() == null ? List.of() : author.getInterests())))
                    .toLowerCase();
            double textScore = 0;
            for (String token : tokens) if (haystack.contains(token)) textScore += 1.0;
            if (tokens.isEmpty()) textScore = 0.2;
            if (textScore <= 0) continue;

            double[] components = affinity.get(post.getAuthorId().intValue());
            double affinityScore = components == null ? 0 : components[0];
            double score = textScore * (1.0 + 0.6 * affinityScore) + 0.05 * engagement(post);
            RecommendationSource source = components != null && components[3] > 0
                    ? RecommendationSource.BASE : RecommendationSource.PREFERENCE;
            String reason = components != null && components[3] > 0
                    ? "Related through the committee network" : "Semantically related";
            scored.add(new ScoredPost(post, score, reason, source));
        }
        scored.sort(Comparator.comparingDouble(ScoredPost::score).reversed());
        int from = (page - 1) * size;
        int to = Math.min(from + size, scored.size());
        List<ScoredPost> items = from >= scored.size() ? List.of() : scored.subList(from, to);

        Map<String, Object> output = new LinkedHashMap<>();
        output.put("total", scored.size());
        output.put("records", items.stream().map(this::present).toList());
        return output;
    }

    public List<Map<String, Object>> suggestedUsers(int userId, int requestedCount) {
        int count = Math.min(30, Math.max(1, requestedCount));
        DynamicNodeOverlayService.Overlay overlay = overlayService.overlayFor(userId);
        Map<Integer, double[]> affinity = affinity(userId, overlay);
        Map<Integer, Double> popularity = authorPopularity(posts(), userId);

        Set<Integer> candidates = new LinkedHashSet<>(overlay.candidateIds());
        candidates.addAll(affinity.keySet());
        candidates.addAll(popularity.keySet());
        candidates.remove(userId);
        candidates.removeAll(overlay.following());

        List<PersonScore> ranked = new ArrayList<>();
        for (Integer authorId : candidates) {
            if (authorId == null) continue;
            double[] components = affinity.get(authorId);
            double networkScore = components == null ? 0 : components[0];
            double popularityScore = popularity.getOrDefault(authorId, 0.0);
            RecommendationSource source = sourceForPerson(authorId, components, overlay, popularityScore);
            ranked.add(new PersonScore(
                    authorId,
                    networkScore + 0.12 * popularityScore,
                    components,
                    popularityScore,
                    source,
                    false));
        }
        ranked.sort(Comparator.comparingDouble(PersonScore::score).reversed()
                .thenComparingInt(PersonScore::authorId));

        double explorationRatio =
                DynamicNodeOverlayService.explorationRatio(overlay.interactionCount());
        long seed = Objects.hash(userId, LocalDate.now(ZoneOffset.UTC),
                recommendationVersion(), "people");
        List<PersonScore> selected = mixPeople(ranked, count, explorationRatio, seed);
        hydrate(selected.stream().map(PersonScore::authorId).toList());

        List<Map<String, Object>> output = new ArrayList<>();
        for (PersonScore candidate : selected) {
            UserDTO user = userCache.get(candidate.authorId());
            if (user == null) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("user", user);
            item.put("score", round(candidate.score()));
            item.put("source", candidate.source().name());
            item.put("reason", candidate.explore()
                    ? "Explore a new author"
                    : reasonForPerson(candidate, overlay));
            AuthorInteractionDTO evidence = overlay.evidence().get(candidate.authorId());
            if (evidence != null) {
                item.put("evidence", Map.of(
                        "likedPosts", evidence.likeCount(),
                        "favoritePosts", evidence.favoriteCount()));
            }
            output.add(item);
        }
        return output;
    }

    private List<ScoredPost> mixPosts(List<ScoredPost> ranked, double ratio,
                                      int pageSize, long seed) {
        if (ranked.isEmpty()) return List.of();
        List<ScoredPost> exploration = diversifiedRandomPosts(ranked, seed);
        List<ScoredPost> output = new ArrayList<>(ranked.size());
        Set<Long> used = new HashSet<>();
        int[] rankedIndex = {0};
        int[] explorationIndex = {0};

        while (output.size() < ranked.size()) {
            int pageLength = Math.min(pageSize, ranked.size() - output.size());
            int explorationSlots = Math.min(pageLength, (int) Math.ceil(pageLength * ratio));
            Set<Integer> positions = distributedPositions(pageLength, explorationSlots);
            for (int position = 0; position < pageLength; position++) {
                ScoredPost selected;
                if (positions.contains(position)) {
                    selected = nextUnused(exploration, explorationIndex, used);
                    if (selected != null) {
                        selected = new ScoredPost(selected.post(), selected.score(),
                                "Explore something new", RecommendationSource.EXPLORE);
                    }
                } else {
                    selected = nextUnused(ranked, rankedIndex, used);
                }
                if (selected == null) selected = nextUnused(ranked, rankedIndex, used);
                if (selected == null) selected = nextUnused(exploration, explorationIndex, used);
                if (selected == null) break;
                used.add(selected.post().getId());
                output.add(selected);
            }
        }
        return output;
    }

    private List<ScoredPost> diversifiedRandomPosts(List<ScoredPost> ranked, long seed) {
        List<ScoredPost> shuffled = new ArrayList<>(ranked);
        Collections.shuffle(shuffled, new Random(seed));
        List<ScoredPost> result = new ArrayList<>(shuffled.size());
        Set<Long> included = new HashSet<>();
        Set<Long> authors = new HashSet<>();
        Set<String> fields = new HashSet<>();

        for (ScoredPost item : shuffled) {
            Long authorId = item.post().getAuthorId();
            String field = item.post().getField();
            if (!authors.contains(authorId) && !fields.contains(field)) {
                result.add(item);
                included.add(item.post().getId());
                authors.add(authorId);
                fields.add(field);
            }
        }
        for (ScoredPost item : shuffled) {
            if (!included.contains(item.post().getId())
                    && authors.add(item.post().getAuthorId())) {
                result.add(item);
                included.add(item.post().getId());
            }
        }
        for (ScoredPost item : shuffled) {
            if (included.add(item.post().getId())) result.add(item);
        }
        return result;
    }

    private ScoredPost nextUnused(List<ScoredPost> source, int[] index, Set<Long> used) {
        while (index[0] < source.size()) {
            ScoredPost item = source.get(index[0]++);
            if (!used.contains(item.post().getId())) return item;
        }
        return null;
    }

    private List<PersonScore> mixPeople(List<PersonScore> ranked, int count,
                                        double ratio, long seed) {
        if (ranked.isEmpty()) return List.of();
        int resultSize = Math.min(count, ranked.size());
        int explorationSlots = resultSize <= 2
                ? 0
                : Math.min(resultSize - 1, (int) Math.ceil(resultSize * ratio));
        Set<Integer> positions = distributedPositions(resultSize, explorationSlots);
        List<PersonScore> randomized = new ArrayList<>(ranked);
        Collections.shuffle(randomized, new Random(seed));

        List<PersonScore> output = new ArrayList<>(resultSize);
        Set<Integer> used = new HashSet<>();
        int rankedIndex = 0;
        int randomIndex = 0;
        for (int position = 0; position < resultSize; position++) {
            PersonScore selected = null;
            boolean explore = positions.contains(position);
            List<PersonScore> source = explore ? randomized : ranked;
            int index = explore ? randomIndex : rankedIndex;
            while (index < source.size()) {
                PersonScore candidate = source.get(index++);
                if (used.add(candidate.authorId())) {
                    selected = new PersonScore(
                            candidate.authorId(),
                            candidate.score(),
                            candidate.components(),
                            candidate.popularity(),
                            explore ? RecommendationSource.EXPLORE : candidate.source(),
                            explore);
                    break;
                }
            }
            if (explore) randomIndex = index;
            else rankedIndex = index;
            if (selected == null) {
                for (PersonScore candidate : ranked) {
                    if (used.add(candidate.authorId())) {
                        selected = candidate;
                        break;
                    }
                }
            }
            if (selected != null) output.add(selected);
        }
        return output;
    }

    private Set<Integer> distributedPositions(int length, int slots) {
        if (slots <= 0 || length <= 0) return Set.of();
        Set<Integer> positions = new LinkedHashSet<>();
        for (int index = 1; index <= slots; index++) {
            int position = (int) Math.round(index * (length + 1.0) / (slots + 1.0)) - 1;
            position = Math.max(0, Math.min(length - 1, position));
            while (positions.contains(position) && position < length - 1) position++;
            while (positions.contains(position) && position > 0) position--;
            positions.add(position);
        }
        return positions;
    }

    private Map<Integer, Double> authorPopularity(List<PostDTO> posts, int userId) {
        Map<Integer, Double> raw = new HashMap<>();
        for (PostDTO post : posts) {
            if (post == null || post.getAuthorId() == null
                    || post.getAuthorId().intValue() == userId) continue;
            raw.merge(post.getAuthorId().intValue(), 1.0 + engagement(post), Double::sum);
        }
        double max = raw.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        if (max <= 0) return Map.of();
        Map<Integer, Double> normalized = new HashMap<>();
        raw.forEach((authorId, value) -> normalized.put(authorId, value / max));
        return normalized;
    }

    private RecommendationSource sourceForPost(
            int authorId,
            double[] components,
            DynamicNodeOverlayService.Overlay overlay,
            double selectedPreference,
            double learnedPreference) {
        if (overlay.behavior().getOrDefault(authorId, 0.0) > 0 || learnedPreference > 0) {
            return RecommendationSource.BEHAVIOR;
        }
        if (overlay.following().contains(authorId)) return RecommendationSource.FOLLOWING;
        if (selectedPreference > 0 || overlay.semantic().getOrDefault(authorId, 0.0) > 0) {
            return RecommendationSource.PREFERENCE;
        }
        if (hasBaseSignal(components)) return RecommendationSource.BASE;
        return RecommendationSource.POPULAR;
    }

    private RecommendationSource sourceForPerson(
            int authorId,
            double[] components,
            DynamicNodeOverlayService.Overlay overlay,
            double popularity) {
        if (overlay.behavior().getOrDefault(authorId, 0.0) > 0) {
            return RecommendationSource.BEHAVIOR;
        }
        if (overlay.semantic().getOrDefault(authorId, 0.0) > 0) {
            return RecommendationSource.PREFERENCE;
        }
        if (hasBaseSignal(components)) return RecommendationSource.BASE;
        return popularity > 0 ? RecommendationSource.POPULAR : RecommendationSource.EXPLORE;
    }

    private String reasonForPost(
            int authorId,
            double[] components,
            DynamicNodeOverlayService.Overlay overlay,
            RecommendationSource source) {
        if (source == RecommendationSource.BEHAVIOR) {
            AuthorInteractionDTO evidence = overlay.evidence().get(authorId);
            if (evidence != null && evidence.favoriteCount() > 0) {
                return "Inspired by posts you saved";
            }
            if (evidence != null && evidence.likeCount() > 0) {
                return "Inspired by posts you liked";
            }
            return "Inspired by topics you engage with";
        }
        if (source == RecommendationSource.FOLLOWING) return "From an author you follow";
        if (source == RecommendationSource.PREFERENCE) return "Matches your selected interests";
        if (source == RecommendationSource.BASE) return baseReason(components);
        return "Popular in the community";
    }

    private String reasonForPerson(PersonScore candidate,
                                   DynamicNodeOverlayService.Overlay overlay) {
        AuthorInteractionDTO evidence = overlay.evidence().get(candidate.authorId());
        if (evidence != null) {
            if (evidence.favoriteCount() > 0 && evidence.likeCount() > 0) {
                return "You saved " + evidence.favoriteCount() + " "
                        + postWord(evidence.favoriteCount()) + " and liked "
                        + evidence.likeCount() + " " + postWord(evidence.likeCount())
                        + " by this author";
            }
            if (evidence.favoriteCount() > 0) {
                return "You saved " + evidence.favoriteCount() + " "
                        + postWord(evidence.favoriteCount()) + " by this author";
            }
            return "You liked " + evidence.likeCount() + " "
                    + postWord(evidence.likeCount()) + " by this author";
        }
        if (candidate.source() == RecommendationSource.PREFERENCE) {
            return "Shares your selected interests";
        }
        if (candidate.source() == RecommendationSource.BEHAVIOR) {
            return "Similar to authors you like";
        }
        if (candidate.source() == RecommendationSource.BASE) {
            return baseReason(candidate.components());
        }
        return "Popular author";
    }

    private String baseReason(double[] components) {
        if (components == null) return "Popular in the community";
        double structural = components[1] * model.alpha;
        double semantic = components[2] * model.beta;
        double cross = components[3] * model.gamma;
        if (cross >= structural && cross >= semantic && cross > 0) {
            return "Related through the committee network";
        }
        if (structural >= semantic && structural > 0) {
            return "Related through the collaboration network";
        }
        if (semantic > 0) return "Similar research interests";
        return "Popular in the community";
    }

    private boolean hasBaseSignal(double[] components) {
        return components != null && (components[1] > 0 || components[2] > 0 || components[3] > 0);
    }

    private Map<String, Object> present(ScoredPost scoredPost) {
        PostDTO post = scoredPost.post();
        UserDTO author = userCache.get(post.getAuthorId().intValue());
        if (author != null) {
            post.setAuthorName(author.getDisplayName());
            post.setAuthorAvatar(author.getAvatar());
            post.setAuthorPosition(author.getPosition());
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("post", post);
        item.put("score", round(scoredPost.score()));
        item.put("source", scoredPost.source().name());
        item.put("reason", scoredPost.reason());
        return item;
    }

    private double engagement(PostDTO post) {
        int likes = nonNull(post.getLikeCount());
        int favorites = nonNull(post.getFavoriteCount());
        int comments = nonNull(post.getCommentCount());
        return Math.log1p(likes + 2.0 * favorites + comments);
    }

    private int nonNull(Integer value) {
        return value == null ? 0 : value;
    }

    private long maxPostId(List<PostDTO> posts) {
        long maximum = 1;
        for (PostDTO post : posts) {
            if (post != null && post.getId() != null) maximum = Math.max(maximum, post.getId());
        }
        return maximum;
    }

    private double safeDouble(Object value) {
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (Exception exception) {
            return 0;
        }
    }

    private String recommendationVersion() {
        try {
            String version = redis.opsForValue().get("lbn:rec:version");
            return version == null ? "0" : version;
        } catch (Exception exception) {
            return "0";
        }
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String postWord(int count) {
        return count == 1 ? "post" : "posts";
    }

    private double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private enum RecommendationSource {
        BASE,
        PREFERENCE,
        BEHAVIOR,
        FOLLOWING,
        POPULAR,
        EXPLORE
    }

    private record ScoredPost(
            PostDTO post,
            double score,
            String reason,
            RecommendationSource source
    ) {
    }

    private record PersonScore(
            int authorId,
            double score,
            double[] components,
            double popularity,
            RecommendationSource source,
            boolean explore
    ) {
    }
}
