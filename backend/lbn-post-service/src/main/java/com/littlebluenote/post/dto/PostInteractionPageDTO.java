package com.littlebluenote.post.dto;

import java.util.List;

public record PostInteractionPageDTO(
        long total,
        int page,
        int size,
        List<PostInteractionDTO> records
) {
}
