package com.bank.management.ledger.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class BusinessDayTest {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");

    @Test
    void halfPastMidnightInCasablancaIsAlreadyTheNextDayEvenThoughUtcIsStillYesterday() {
        // 2026-11-28 23:30 UTC = 2026-11-29 00:30 in Casablanca (UTC+1 in November).
        BusinessDay day = BusinessDay.containing(Instant.parse("2026-11-28T23:30:00Z"), CASABLANCA);

        assertEquals(Instant.parse("2026-11-28T23:00:00Z"), day.start());
        assertEquals(Instant.parse("2026-11-29T23:00:00Z"), day.end());
    }

    @Test
    void justBeforeLocalMidnightBelongsToThatDay() {
        BusinessDay day = BusinessDay.containing(Instant.parse("2026-11-28T22:59:59Z"), CASABLANCA);

        assertEquals(Instant.parse("2026-11-27T23:00:00Z"), day.start());
        assertEquals(Instant.parse("2026-11-28T23:00:00Z"), day.end());
    }
}
