package com.bank.management.fraud.rule;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Task 5.2: rules stay in memory 60 s, and a rule change empties the cache at once. */
class FraudRuleCacheTest {
    private final MovableClock clock = new MovableClock(Instant.parse("2026-06-15T10:00:00Z"));
    private final AtomicInteger loads = new AtomicInteger();
    private final Supplier<List<FraudRule>> loader = () -> {
        int load = loads.incrementAndGet();
        return List.of(new HighAmountRule("LOAD_" + load, 10, BigDecimal.TEN));
    };
    private final FraudRuleCache cache = new FraudRuleCache(loader, clock);

    @Test
    void readsTheDatabaseOnceForSixtySeconds() {
        assertThat(cache.rules()).extracting(FraudRule::code).containsExactly("LOAD_1");

        clock.advance(Duration.ofSeconds(59));
        assertThat(cache.rules()).extracting(FraudRule::code).containsExactly("LOAD_1");
        assertThat(loads).hasValue(1);
    }

    @Test
    void readsAgainAfterSixtySeconds() {
        cache.rules();

        clock.advance(Duration.ofSeconds(60));
        assertThat(cache.rules()).extracting(FraudRule::code).containsExactly("LOAD_2");

        // The new copy gets its own 60 s.
        clock.advance(Duration.ofSeconds(30));
        assertThat(cache.rules()).extracting(FraudRule::code).containsExactly("LOAD_2");
    }

    @Test
    void evictMakesTheNextCheckReadAgain() {
        cache.rules();

        cache.evict();

        assertThat(cache.rules()).extracting(FraudRule::code).containsExactly("LOAD_2");
        assertThat(loads).hasValue(2);
    }

    /**
     * Task 5.6: a check is reading the rules when an admin's change commits and empties the cache. That
     * check uses what it read, but must not keep it: the very next check reads the new rules.
     */
    @Test
    void aLoadThatOverlapsAChangeIsNotKept() {
        AtomicReference<FraudRuleCache> overlapping = new AtomicReference<>();
        AtomicInteger reads = new AtomicInteger();
        overlapping.set(new FraudRuleCache(() -> {
            int read = reads.incrementAndGet();
            if (read == 1) {
                overlapping.get().evict(); // the admin's change lands while this read is running
            }
            return List.of(new HighAmountRule("READ_" + read, 10, BigDecimal.TEN));
        }, clock));

        assertThat(overlapping.get().rules()).extracting(FraudRule::code).containsExactly("READ_1");
        assertThat(overlapping.get().rules()).extracting(FraudRule::code).containsExactly("READ_2");
        // That copy started after the change, so it is kept as usual.
        assertThat(overlapping.get().rules()).extracting(FraudRule::code).containsExactly("READ_2");
        assertThat(reads).hasValue(2);
    }

    /** A clock a test can move forward, instead of sleeping. */
    private static final class MovableClock extends Clock {
        private Instant now;

        MovableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
