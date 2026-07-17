package com.littlebluenote.recommend.engine;

import com.littlebluenote.common.Result;
import com.littlebluenote.common.dto.AuthorInteractionDTO;
import com.littlebluenote.common.dto.PostDTO;
import com.littlebluenote.common.dto.UserDTO;
import com.littlebluenote.recommend.client.PostClient;
import com.littlebluenote.recommend.client.UserClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.*;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class RecommendEngineTest {

    private MlhrModel model;
    private PostClient postClient;
    private UserClient userClient;
    private StringRedisTemplate redis;
    private DynamicNodeOverlayService overlayService;
    private HashOperations<String, Object, Object> hashOperations;
    private ValueOperations<String, String> valueOperations;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        model = new MlhrModel();
        model.load();
        postClient = mock(PostClient.class);
        userClient = mock(UserClient.class);
        redis = mock(StringRedisTemplate.class);
        overlayService = mock(DynamicNodeOverlayService.class);
        hashOperations = mock(HashOperations.class);
        valueOperations = mock(ValueOperations.class);
        when(redis.opsForHash()).thenReturn(hashOperations);
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(hashOperations.entries(anyString())).thenReturn(Map.of());
        when(valueOperations.get(anyString())).thenReturn("test");
        when(overlayService.overlayFor(anyInt()))
                .thenReturn(DynamicNodeOverlayService.Overlay.empty());
        when(postClient.interactionAuthors(anyLong())).thenReturn(Result.ok(List.of()));
        when(userClient.batch(anyString())).thenAnswer(invocation -> {
            String csv = invocation.getArgument(0);
            List<UserDTO> users = Arrays.stream(csv.split(","))
                    .filter(value -> !value.isBlank())
                    .map(Integer::valueOf)
                    .map(this::user)
                    .toList();
            return Result.ok(users);
        });
    }

    @Test
    void feedRanksNetworkNeighborAboveUnrelatedAndOwnContent() {
        RecommendEngine engine = new RecommendEngine(model, postClient, userClient, redis, overlayService);
        Map<Integer, double[]> affinity = engine.affinity(1);
        int neighbor = affinity.entrySet().stream()
                .max(Comparator.comparingDouble(entry -> entry.getValue()[0]))
                .orElseThrow()
                .getKey();
        int unrelated = model.users().stream()
                .filter(id -> id != 1 && !affinity.containsKey(id))
                .findFirst()
                .orElseThrow();

        when(postClient.all()).thenReturn(Result.ok(List.of(
                post(100L, 1L),
                post(99L, (long) unrelated),
                post(98L, (long) neighbor)
        )));

        Map<String, Object> result = engine.feed(1, 1, 10);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) result.get("records");

        assertEquals(2, records.size());
        PostDTO first = (PostDTO) records.get(0).get("post");
        assertEquals(neighbor, first.getAuthorId().intValue());
        assertNotEquals(1L, first.getAuthorId());
        assertTrue((double) records.get(0).get("score") >= (double) records.get(1).get("score"));
    }

    @Test
    void crossLayerBoostRaisesAffinityByConfiguredModulation() {
        int source = model.users().stream()
                .filter(id -> !model.cross(id).isEmpty())
                .findFirst()
                .orElseThrow();
        int target = model.cross(source).get(0).id;
        when(hashOperations.entries(anyString()))
                .thenReturn(Map.of())
                .thenReturn(Map.of(String.valueOf(target), "1.5"));

        RecommendEngine engine = new RecommendEngine(model, postClient, userClient, redis, overlayService);
        double baseline = engine.affinity(source).get(target)[0];
        double boosted = engine.affinity(source).get(target)[0];
        double expected = model.modulationSc * 1.5 * (1 + model.modulationLb);

        assertEquals(expected, boosted - baseline, 1.0e-9);
    }

    @Test
    void peopleSuggestionsPrioritizeAuthorsWithFavoriteEvidence() {
        RecommendEngine engine = new RecommendEngine(model, postClient, userClient, redis, overlayService);
        Map<Integer, double[]> affinity = engine.affinity(1);
        int behaviorAuthor = model.users().stream()
                .filter(id -> id != 1 && !affinity.containsKey(id))
                .findFirst()
                .orElseThrow();
        AuthorInteractionDTO evidence =
                new AuthorInteractionDTO((long) behaviorAuthor, 0, 3, LocalDateTime.now());
        when(overlayService.overlayFor(1)).thenReturn(new DynamicNodeOverlayService.Overlay(
                Map.of(),
                Map.of(behaviorAuthor, 1.0),
                Map.of(),
                Set.of(),
                Map.of(behaviorAuthor, evidence),
                Set.of(behaviorAuthor),
                3,
                Set.of()));

        List<Map<String, Object>> suggestions = engine.suggestedUsers(1, 1);

        assertEquals(1, suggestions.size());
        UserDTO first = (UserDTO) suggestions.get(0).get("user");
        assertEquals(behaviorAuthor, first.getId().intValue());
        assertTrue(String.valueOf(suggestions.get(0).get("reason")).contains("saved"));
    }

    @Test
    void coldStartFeedUsesThirtyPercentExplorationWithoutPaginationDuplicates() {
        RecommendEngine engine = new RecommendEngine(model, postClient, userClient, redis, overlayService);
        List<PostDTO> candidates = new ArrayList<>();
        for (int index = 0; index < 24; index++) {
            PostDTO post = post(200L - index, 20L + index);
            post.setField("Field " + (index % 6));
            candidates.add(post);
        }
        when(postClient.all()).thenReturn(Result.ok(candidates));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> first = (List<Map<String, Object>>)
                engine.feed(1, 1, 12).get("records");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> second = (List<Map<String, Object>>)
                engine.feed(1, 2, 12).get("records");

        assertEquals(4, first.stream()
                .filter(item -> "EXPLORE".equals(item.get("source")))
                .count());
        Set<Long> ids = new HashSet<>();
        first.forEach(item -> assertTrue(ids.add(((PostDTO) item.get("post")).getId())));
        second.forEach(item -> assertTrue(ids.add(((PostDTO) item.get("post")).getId())));
        assertEquals(24, ids.size());
    }

    @Test
    void peopleSuggestionsExcludeAlreadyFollowedUsers() {
        RecommendEngine engine = new RecommendEngine(model, postClient, userClient, redis, overlayService);
        int newUserId = 10_000;
        when(overlayService.overlayFor(newUserId)).thenReturn(new DynamicNodeOverlayService.Overlay(
                Map.of(),
                Map.of(),
                Map.of(),
                Set.of(2),
                Map.of(),
                Set.of(2, 3),
                5,
                Set.of()));
        when(postClient.all()).thenReturn(Result.ok(List.of(post(10L, 2L), post(9L, 3L))));

        List<Map<String, Object>> suggestions = engine.suggestedUsers(newUserId, 5);

        assertEquals(1, suggestions.size());
        assertEquals(3L, ((UserDTO) suggestions.get(0).get("user")).getId());
    }

    private UserDTO user(int id) {
        UserDTO user = new UserDTO();
        user.setId((long) id);
        user.setDisplayName("User " + id);
        user.setInterests(List.of());
        return user;
    }

    private PostDTO post(long id, long authorId) {
        PostDTO post = new PostDTO();
        post.setId(id);
        post.setAuthorId(authorId);
        post.setField("Test field");
        post.setContent("Test recommendation post");
        post.setTags("");
        post.setLikeCount(0);
        post.setFavoriteCount(0);
        post.setCommentCount(0);
        return post;
    }
}
