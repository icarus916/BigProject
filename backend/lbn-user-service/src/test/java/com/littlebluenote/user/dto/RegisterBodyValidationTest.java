package com.littlebluenote.user.dto;

import com.littlebluenote.common.TopicCatalog;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RegisterBodyValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void registrationRejectsChineseUsername() {
        RegisterBody body = new RegisterBody("测试user", "Valid display name", "password123", List.of());

        assertTrue(validator.validate(body).stream()
                .anyMatch(violation -> violation.getPropertyPath().toString().equals("username")));
    }

    @Test
    void registrationAcceptsAsciiUsername() {
        RegisterBody body = new RegisterBody("alice_01", "Alice", "password123",
                List.of("Education & Science"));

        assertTrue(validator.validate(body).isEmpty());
    }

    @Test
    void registrationRejectsMoreThanFiveInterests() {
        RegisterBody body = new RegisterBody("alice_01", "Alice", "password123",
                List.of("a", "b", "c", "d", "e", "f"));

        assertTrue(validator.validate(body).stream()
                .anyMatch(violation -> violation.getPropertyPath().toString().equals("interests")));
    }

    @Test
    void topicCatalogRejectsUnknownTopicsAndRemovesDuplicates() {
        assertThrows(IllegalArgumentException.class,
                () -> TopicCatalog.normalizeInterests(List.of("Unknown topic")));
        assertEquals(List.of("Education & Science"),
                TopicCatalog.normalizeInterests(List.of(
                        "Education & Science",
                        "Education & Science")));
    }
}
