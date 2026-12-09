package com.bank.management.notification.test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The {@link Clock} every Spring test gets (it is {@code @Primary}, so it wins over the real
 * one from ClockConfiguration).
 *
 * <p>By default it <i>is</i> the real clock, so no test notices it. A test that needs a fixed
 * moment calls {@link #pinAt}, then {@link #advance} to jump forward ("48 hours later" in one
 * line). {@link TestClockResetListener} unpins it after every test method, so a pinned time can
 * never leak into the next test.
 */
@Component
@Primary
@Profile("test")
public class TestClock extends Clock {
    /** The pinned moment, or null for "real time". Shared with the zone views of this clock. */
    private final AtomicReference<Instant> pinned;
    private final ZoneId zone;

    public TestClock() {
        this(new AtomicReference<>(), ZoneOffset.UTC);
    }

    private TestClock(AtomicReference<Instant> pinned, ZoneId zone) {
        this.pinned = pinned;
        this.zone = zone;
    }

    public void pinAt(Instant instant) {
        pinned.set(Objects.requireNonNull(instant, "instant"));
    }

    /** Moves a pinned clock forward. */
    public void advance(Duration duration) {
        pinned.updateAndGet(current -> {
            if (current == null) {
                throw new IllegalStateException("Pin the clock before advancing it");
            }
            return current.plus(duration);
        });
    }

    /** Back to the real time. */
    public void reset() {
        pinned.set(null);
    }

    @Override
    public Instant instant() {
        Instant current = pinned.get();
        return current != null ? current : Instant.now();
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    /** {@code clock.withZone(Casablanca)} must still follow the pinned time: same reference. */
    @Override
    public Clock withZone(ZoneId newZone) {
        return new TestClock(pinned, newZone);
    }
}
