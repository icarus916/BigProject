package com.littlebluenote.post.dto;

import com.littlebluenote.post.entity.Post;

import java.time.LocalDateTime;

/**
 * Normalized interaction relation exposed to the frontend.
 *
 * authorId comes from lbn_post rather than being duplicated in lbn_like/lbn_favorite,
 * so the API still exposes (postId, authorId, userId) without creating stale data.
 */
public record PostInteractionDTO(
        Long postId,
        Long authorId,
        Long userId,
        LocalDateTime interactedAt,
        Post post
) {
}
