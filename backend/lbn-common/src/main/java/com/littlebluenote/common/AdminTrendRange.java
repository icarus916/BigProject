package com.littlebluenote.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public record AdminTrendRange(String key, LocalDateTime start, int pointCount,
                              ChronoUnit unit, String sqlPattern) {
    private static final DateTimeFormatter HOUR_KEY = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:00");
    private static final DateTimeFormatter DAY_KEY = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter HOUR_LABEL = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("MM-dd");

    public static AdminTrendRange parse(String value) {
        String normalized = value == null ? "7d" : value.strip().toLowerCase(Locale.ROOT);
        LocalDateTime now = LocalDateTime.now();
        return switch (normalized) {
            case "24h" -> new AdminTrendRange("24h",
                    now.truncatedTo(ChronoUnit.HOURS).minusHours(23),
                    24, ChronoUnit.HOURS, "%Y-%m-%d %H:00");
            case "30d" -> new AdminTrendRange("30d",
                    LocalDate.now().minusDays(29).atStartOfDay(),
                    30, ChronoUnit.DAYS, "%Y-%m-%d");
            default -> new AdminTrendRange("7d",
                    LocalDate.now().minusDays(6).atStartOfDay(),
                    7, ChronoUnit.DAYS, "%Y-%m-%d");
        };
    }

    public List<LocalDateTime> buckets() {
        List<LocalDateTime> buckets = new ArrayList<>(pointCount);
        for (int i = 0; i < pointCount; i++) {
            buckets.add(start.plus(i, unit));
        }
        return buckets;
    }

    public String bucketKey(LocalDateTime bucket) {
        return bucket.format(unit == ChronoUnit.HOURS ? HOUR_KEY : DAY_KEY);
    }

    public String label(LocalDateTime bucket) {
        return bucket.format(unit == ChronoUnit.HOURS ? HOUR_LABEL : DAY_LABEL);
    }
}
