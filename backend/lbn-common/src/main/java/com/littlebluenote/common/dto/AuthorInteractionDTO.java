package com.littlebluenote.common.dto;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Aggregated evidence that a user is interested in one post author.
 */
public record AuthorInteractionDTO(
        Long authorId,
        int likeCount,
        int favoriteCount,
        LocalDateTime latestInteractionAt
) implements Serializable {
}
