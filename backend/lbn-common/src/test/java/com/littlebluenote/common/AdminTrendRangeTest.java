package com.littlebluenote.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AdminTrendRangeTest {
    @Test
    void createsExpectedBucketCounts() {
        assertEquals(24, AdminTrendRange.parse("24h").buckets().size());
        assertEquals(7, AdminTrendRange.parse("7d").buckets().size());
        assertEquals(30, AdminTrendRange.parse("30d").buckets().size());
    }

    @Test
    void fallsBackToSevenDaysForUnknownRanges() {
        AdminTrendRange range = AdminTrendRange.parse("unexpected");
        assertEquals("7d", range.key());
        assertEquals(7, range.pointCount());
    }
}
