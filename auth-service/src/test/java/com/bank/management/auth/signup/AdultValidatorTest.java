package com.bank.management.auth.signup;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** The minimum age rule (DESIGN §7), with "today" pinned by a fixed Clock. */
class AdultValidatorTest {

    private static AdultValidator at(String instant) {
        return new AdultValidator(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), "Africa/Casablanca");
    }

    @Test
    void eighteenTodayIsAccepted() {
        AdultValidator validator = at("2026-06-15T12:00:00Z");

        assertThat(validator.isValid(LocalDate.of(2008, 6, 15), null)).isTrue();
        assertThat(validator.isValid(LocalDate.of(1970, 1, 1), null)).isTrue();
    }

    @Test
    void oneDayShortIsRefused() {
        assertThat(at("2026-06-15T12:00:00Z").isValid(LocalDate.of(2008, 6, 16), null)).isFalse();
    }

    @Test
    void futureDateIsRefused() {
        assertThat(at("2026-06-15T12:00:00Z").isValid(LocalDate.of(2030, 1, 1), null)).isFalse();
    }

    /**
     * 23:30 UTC on 14 June is already 00:30 on 15 June in Casablanca (UTC+1). The bank's day
     * counts: the customer turns 18 on the 15th and is accepted.
     */
    @Test
    void usesTheBankDayNotUtc() {
        assertThat(at("2026-06-14T23:30:00Z").isValid(LocalDate.of(2008, 6, 15), null)).isTrue();
    }

    /** Born 29 February: 18 on 28 February of a non-leap year. */
    @Test
    void leapDayBirthday() {
        assertThat(at("2026-02-28T12:00:00Z").isValid(LocalDate.of(2008, 2, 29), null)).isTrue();
        assertThat(at("2026-02-27T12:00:00Z").isValid(LocalDate.of(2008, 2, 29), null)).isFalse();
    }

    @Test
    void nullIsLeftToNotNull() {
        assertThat(at("2026-06-15T12:00:00Z").isValid(null, null)).isTrue();
    }
}
