package com.littlebluenote.user.dto;

import jakarta.validation.constraints.Size;

import java.util.List;

public record ProfileUpdateBody(
        @Size(max = 1000, message = "Bio cannot exceed 1000 characters")
        String bio,

        @Size(max = 5, message = "Choose no more than 5 interest topics")
        List<String> interests
) {
}
