package com.bank.management.fraud.rule;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Task 5.2: each rule of DESIGN §9 on its own, with a fixed {@link Clock} and made-up history. No
 * Spring, no database: these run in milliseconds.
 *
 * <p>Dates are in June 2026, when Casablanca is UTC+1 in every JDK's time-zone data. After
 * 2026-09-20 Morocco is UTC+0, and an old JDK would still say +1 (DESIGN §17).
 */
class FraudRuleTest {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");
    /** 14:00 in Casablanca: daytime, so the night rule stays quiet in the other tests. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-15T13:00:00Z"), ZoneOffset.UTC);
    private static final Instant NOW = CLOCK.instant();
    private static final long FROM = 1;
    private static final long TO = 2;

    private static TransferCheck transfer(String amount) {
        return new TransferCheck("11111111-1111-1111-1111-111111111111", 7, FROM, TO, new BigDecimal(amount));
    }

    @Nested
    class HighAmount {
        private final HighAmountRule rule = new HighAmountRule("HIGH_AMOUNT", 40, new BigDecimal("20000.00"));

        @ParameterizedTest
        @CsvSource({"19999.99, false", "20000.00, true", "20000, true", "150000.00, true"})
        void firesFromTheThresholdUp(String amount, boolean expected) {
            assertThat(rule.triggers(transfer(amount), new FakeHistory(), NOW)).isEqualTo(expected);
        }
    }

    @Nested
    class Velocity {
        private final VelocityRule rule = new VelocityRule("VELOCITY", 50, 5, Duration.ofMinutes(10));

        /** "More than 5 in 10 minutes": 5 earlier checks make this one the 6th. */
        @Test
        void firesOnTheSixthCheckInTenMinutes() {
            FakeHistory history = new FakeHistory();
            for (int minute = 1; minute <= 4; minute++) {
                history.check(NOW.minus(Duration.ofMinutes(minute)));
            }
            assertThat(rule.triggers(transfer("100.00"), history, NOW)).isFalse();

            history.check(NOW.minus(Duration.ofMinutes(5)));
            assertThat(rule.triggers(transfer("100.00"), history, NOW)).isTrue();
        }

        /** Checks older than the window don't count; one exactly 10 minutes old still does. */
        @Test
        void onlyCountsTheLastTenMinutes() {
            FakeHistory history = new FakeHistory();
            for (int i = 0; i < 10; i++) {
                history.check(NOW.minus(Duration.ofMinutes(11)));
            }
            for (int i = 0; i < 4; i++) {
                history.check(NOW.minus(Duration.ofMinutes(2)));
            }
            assertThat(rule.triggers(transfer("100.00"), history, NOW)).isFalse();

            history.check(NOW.minus(Duration.ofMinutes(10)));
            assertThat(rule.triggers(transfer("100.00"), history, NOW)).isTrue();
        }
    }

    @Nested
    class NewDestination {
        private final NewDestinationRule rule = new NewDestinationRule("NEW_DESTINATION", 30, new BigDecimal("3000.00"));

        @Test
        void firesForALargeAmountToSomeoneNew() {
            assertThat(rule.triggers(transfer("3000.00"), new FakeHistory(), NOW)).isTrue();
        }

        @Test
        void quietForAKnownDestination() {
            FakeHistory history = new FakeHistory().completed(FROM, TO);
            assertThat(rule.triggers(transfer("5000.00"), history, NOW)).isFalse();
        }

        /** Known means "I sent money there"; money they sent me doesn't count. */
        @Test
        void aTransferInTheOtherDirectionDoesNotCount() {
            FakeHistory history = new FakeHistory().completed(TO, FROM);
            assertThat(rule.triggers(transfer("5000.00"), history, NOW)).isTrue();
        }

        @Test
        void quietForASmallAmount() {
            assertThat(rule.triggers(transfer("2999.99"), new FakeHistory(), NOW)).isFalse();
        }
    }

    /** The night is Casablanca's night, whatever the server's or the database's time zone. */
    @Nested
    class NightActivity {
        private final NightActivityRule rule =
                new NightActivityRule("NIGHT_ACTIVITY", 20, 0, 5, CASABLANCA, new BigDecimal("2000.00"));

        @ParameterizedTest(name = "{0} UTC = {1} in Casablanca → {2}")
        @CsvSource({
                "2026-06-14T22:59:59Z, 23:59:59, false",
                "2026-06-14T23:00:00Z, 00:00:00, true",
                "2026-06-15T02:30:00Z, 03:30:00, true",
                "2026-06-15T03:59:59Z, 04:59:59, true",
                "2026-06-15T04:00:00Z, 05:00:00, false",
                "2026-06-15T13:00:00Z, 14:00:00, false"})
        void firesBetweenMidnightAndFiveCasablancaTime(String utc, String casablanca, boolean expected) {
            Clock clock = Clock.fixed(Instant.parse(utc), ZoneOffset.UTC);
            assertThat(clock.instant().atZone(CASABLANCA).toLocalTime()).isEqualTo(LocalTime.parse(casablanca));

            assertThat(rule.triggers(transfer("2000.00"), new FakeHistory(), clock.instant())).isEqualTo(expected);
        }

        /** 23:30 UTC is already 00:30 in Casablanca in June: UTC alone would miss it. */
        @Test
        void usesCasablancaTimeNotUtc() {
            Instant halfPastElevenUtc = Instant.parse("2026-06-15T23:30:00Z");
            assertThat(rule.triggers(transfer("2500.00"), new FakeHistory(), halfPastElevenUtc)).isTrue();
        }

        @Test
        void quietForASmallAmountAtNight() {
            Instant night = Instant.parse("2026-06-15T01:00:00Z");
            assertThat(rule.triggers(transfer("1999.99"), new FakeHistory(), night)).isFalse();
        }

        /** A window across midnight, 22:00 → 05:00, is late evening or early morning. */
        @ParameterizedTest
        @CsvSource({"2026-06-15T20:59:00Z, false", "2026-06-15T21:00:00Z, true", "2026-06-15T02:00:00Z, true",
                "2026-06-15T04:00:00Z, false"})
        void windowCanCrossMidnight(String utc, boolean expected) {
            NightActivityRule late = new NightActivityRule("LATE", 20, 22, 5, CASABLANCA, new BigDecimal("2000.00"));
            assertThat(late.triggers(transfer("2000.00"), new FakeHistory(), Instant.parse(utc))).isEqualTo(expected);
        }
    }

    @Nested
    class RepeatedFailures {
        private final RepeatedFailuresRule rule =
                new RepeatedFailuresRule("REPEATED_FAILURES", 30, 3, Duration.ofMinutes(60));

        @Test
        void firesFromThreeFailuresInTheLastHour() {
            FakeHistory history = new FakeHistory()
                    .failure(NOW.minus(Duration.ofMinutes(5)))
                    .failure(NOW.minus(Duration.ofMinutes(30)));
            assertThat(rule.triggers(transfer("100.00"), history, NOW)).isFalse();

            history.failure(NOW.minus(Duration.ofMinutes(60)));
            assertThat(rule.triggers(transfer("100.00"), history, NOW)).isTrue();
        }

        @Test
        void olderFailuresDontCount() {
            FakeHistory history = new FakeHistory()
                    .failure(NOW.minus(Duration.ofMinutes(61)))
                    .failure(NOW.minus(Duration.ofMinutes(90)))
                    .failure(NOW.minus(Duration.ofMinutes(5)));
            assertThat(rule.triggers(transfer("100.00"), history, NOW)).isFalse();
        }
    }
}
