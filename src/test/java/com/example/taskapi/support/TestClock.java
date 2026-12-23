package com.example.taskapi.support;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/** A frozen "now" so that every date-dependent rule is deterministic. */
public final class TestClock {

    public static final Instant NOW = Instant.parse("2024-05-11T09:00:00Z");
    public static final LocalDate TODAY = LocalDate.of(2024, 5, 11);
    public static final Clock FIXED = Clock.fixed(NOW, ZoneOffset.UTC);

    private TestClock() {
    }
}
