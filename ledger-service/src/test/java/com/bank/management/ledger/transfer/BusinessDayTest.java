package com.bank.management.ledger.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/**
 * June 2026: Casablanca is UTC+1 in every version of the time-zone data. From 2026-09-20 Morocco
 * is on UTC+0 for good (tzdata 2026c), and a Java older than that still says UTC+1: a date after
 * the switch would give different answers on different machines.
 */
class BusinessDayTest {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");

    @Test
    void halfPastMidnightInCasablancaIsAlreadyTheNextDayEvenThoughUtcIsStillYesterday() {
        // 2026-06-14 23:30 UTC = 2026-06-15 00:30 in Casablanca (UTC+1 in June).
        BusinessDay day = BusinessDay.containing(Instant.parse("2026-06-14T23:30:00Z"), CASABLANCA);

        assertEquals(Instant.parse("2026-06-14T23:00:00Z"), day.start());
        assertEquals(Instant.parse("2026-06-15T23:00:00Z"), day.end());
    }

    @Test
    void justBeforeLocalMidnightBelongsToThatDay() {
        BusinessDay day = BusinessDay.containing(Instant.parse("2026-06-14T22:59:59Z"), CASABLANCA);

        assertEquals(Instant.parse("2026-06-13T23:00:00Z"), day.start());
        assertEquals(Instant.parse("2026-06-14T23:00:00Z"), day.end());
    }
}
