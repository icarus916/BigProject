package com.littlebluenote.common.dto;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Rebuildable recommendation signals derived from durable post interactions. */
public record InteractionProfileDTO(
        int interactionCount,
        List<AuthorInteractionDTO> authors,
        Map<String, Double> fieldWeights,
        LocalDateTime latestInteractionAt
) implements Serializable {
}
