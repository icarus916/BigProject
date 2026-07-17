package com.littlebluenote.common;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Canonical post and profile topics shared by validation and recommendation services. */
public final class TopicCatalog {

    public static final int MAX_USER_INTERESTS = 5;

    public static final List<String> ALL = List.of(
            "Law & Justice",
            "Medicine & Health",
            "Defense & Security",
            "Economics & Finance",
            "Environment & Energy",
            "Education & Science",
            "Foreign Relations",
            "Agriculture & Rural",
            "Civil Rights & Society",
            "Governance & Reform"
    );

    private static final Set<String> ALLOWED = Set.copyOf(ALL);

    private TopicCatalog() {
    }

    public static List<String> normalizeInterests(List<String> interests) {
        if (interests == null || interests.isEmpty()) return List.of();
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String interest : interests) {
            if (interest == null || interest.isBlank()) continue;
            String value = interest.strip();
            if (!ALLOWED.contains(value)) {
                throw new IllegalArgumentException("Unknown interest topic: " + value);
            }
            normalized.add(value);
        }
        if (normalized.size() > MAX_USER_INTERESTS) {
            throw new IllegalArgumentException("Choose no more than 5 interest topics");
        }
        return List.copyOf(new ArrayList<>(normalized));
    }
}
