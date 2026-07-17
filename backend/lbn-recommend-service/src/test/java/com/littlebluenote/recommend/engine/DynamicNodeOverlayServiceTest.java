package com.littlebluenote.recommend.engine;

import com.littlebluenote.common.dto.AuthorInteractionDTO;
import com.littlebluenote.common.Result;
import com.littlebluenote.common.dto.InteractionProfileDTO;
import com.littlebluenote.common.dto.UserDTO;
import com.littlebluenote.recommend.client.PostClient;
import com.littlebluenote.recommend.client.UserClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DynamicNodeOverlayServiceTest {

    @Test
    void jaccardUsesCanonicalTopicOverlap() {
        assertEquals(0.5, DynamicNodeOverlayService.jaccard(
                Set.of("Education & Science", "Environment & Energy"),
                Set.of("Education & Science")), 1.0e-9);
        assertEquals(0, DynamicNodeOverlayService.jaccard(Set.of(), Set.of("A")));
    }

    @Test
    void favoritesCarryTwiceTheBehaviorWeightOfLikes() {
        LocalDateTime now = LocalDateTime.now();
        double likeStrength = DynamicNodeOverlayService.behaviorStrength(
                new AuthorInteractionDTO(2L, 1, 0, now));
        double favoriteStrength = DynamicNodeOverlayService.behaviorStrength(
                new AuthorInteractionDTO(2L, 0, 1, now));

        assertTrue(favoriteStrength > likeStrength);
    }

    @Test
    void explorationDecaysWithInteractionCount() {
        assertEquals(0.30, DynamicNodeOverlayService.explorationRatio(0));
        assertEquals(0.20, DynamicNodeOverlayService.explorationRatio(4));
        assertEquals(0.10, DynamicNodeOverlayService.explorationRatio(5));
    }

    @Test
    void modeledUsersReceiveReducedReverseEdgesToNewUsers() throws Exception {
        MlhrModel model = new MlhrModel();
        model.load();
        int modeledId = model.users().iterator().next();
        int newUserId = 10_000;
        UserDTO modeled = user(modeledId, "Education & Science");
        UserDTO newcomer = user(newUserId, "Education & Science");

        UserClient userClient = mock(UserClient.class);
        PostClient postClient = mock(PostClient.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(userClient.recommendationCandidates()).thenReturn(Result.ok(List.of(modeled, newcomer)));
        when(userClient.following((long) modeledId)).thenReturn(Result.ok(List.of()));
        when(userClient.following((long) newUserId)).thenReturn(Result.ok(List.of()));
        when(postClient.interactionProfile((long) modeledId))
                .thenReturn(Result.ok(new InteractionProfileDTO(0, List.of(), Map.of(), null)));
        when(postClient.interactionProfile((long) newUserId))
                .thenReturn(Result.ok(new InteractionProfileDTO(0, List.of(), Map.of(), null)));

        DynamicNodeOverlayService service =
                new DynamicNodeOverlayService(userClient, postClient, redis, model);

        assertEquals(0.35, service.overlayFor(modeledId).semantic().get(newUserId), 1.0e-9);
        assertEquals(1.0, service.overlayFor(newUserId).semantic().get(modeledId), 1.0e-9);
    }

    private UserDTO user(int id, String interest) {
        UserDTO user = new UserDTO();
        user.setId((long) id);
        user.setInterests(List.of(interest));
        return user;
    }
}
