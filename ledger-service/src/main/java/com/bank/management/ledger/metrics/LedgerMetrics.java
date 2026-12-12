package com.bank.management.ledger.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * The ledger's own measurements (DESIGN §14), all in one place so the names are easy to find.
 *
 * <p><b>Names.</b> Micrometer writes names with dots; Prometheus turns them into the §14 names:
 * {@code transfers} → {@code transfers_total}, the timer {@code transfer.duration} →
 * {@code transfer_duration_seconds}. Read them at {@code /actuator/metrics/<dotted name>}.
 *
 * <p><b>Percentiles.</b> Timers publish p50, p95 and p99 (the numbers of the §14 results table),
 * visible as {@code <name>.percentile} with a {@code phi} tag. They also publish a histogram, which a
 * Prometheus registry would use if one is added later.
 *
 * <p>Tags are plain strings (enum names), so this package depends on no other ledger package.
 *
 * <p>The outbox metrics live in {@code OutboxPublisher}; HikariCP's pool metrics ({@code hikaricp.*})
 * come from Spring Boot by itself.
 */
@Component
public class LedgerMetrics {
    /** Tag value for {@code fraud.fallback}: the fail policy let a small transfer go unchecked. */
    public static final String FALLBACK_SENT = "sent";
    /** Tag value for {@code fraud.fallback}: the fail policy held a big transfer. */
    public static final String FALLBACK_HELD = "held";
    public static final String COLLISION_RETRIED = "retried";
    public static final String COLLISION_GAVE_UP = "gave_up";

    private final MeterRegistry registry;

    public LedgerMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /**
     * A new transfer request ended with this status. Counts it and records how long the whole request
     * took (checks, fraud call, money transaction). Replays of an idempotency key are not counted:
     * they are the same transfer, not a new one.
     */
    public void transferFinished(String status, long startNanos) {
        Counter.builder("transfers")
                .description("New transfer requests, by final status")
                .tag("status", status)
                .register(registry)
                .increment();
        Timer.builder("transfer.duration")
                .description("Time to answer a new transfer request")
                .tag("status", status)
                .publishPercentiles(0.5, 0.95, 0.99)
                .publishPercentileHistogram()
                .register(registry)
                .record(Duration.ofNanos(System.nanoTime() - startNanos));
    }

    /** The fraud pre-check of a new transfer took this long and gave this decision (UNCHECKED: no answer). */
    public void fraudCheckFinished(String decision, long startNanos) {
        Timer.builder("fraud.check.duration")
                .description("Time of the fraud pre-check, circuit breaker included")
                .tag("decision", decision)
                .publishPercentiles(0.5, 0.95, 0.99)
                .publishPercentileHistogram()
                .register(registry)
                .record(Duration.ofNanos(System.nanoTime() - startNanos));
    }

    /**
     * An optimistic transfer lost a collision (DESIGN §8.5 "Optimistic mode", task 6.7.3):
     * {@link #COLLISION_RETRIED} (it runs step 6 again) or {@link #COLLISION_GAVE_UP} (409 ACCOUNT_BUSY).
     */
    public void transferCollision(String result) {
        Counter.builder("transfer.collisions")
                .description("Optimistic transfers that lost to another transaction on the same account")
                .tag("result", result)
                .register(registry)
                .increment();
    }

    /** fraud-service could not answer, so the fail policy decided: {@link #FALLBACK_SENT} or {@link #FALLBACK_HELD}. */
    public void fraudFallback(String action) {
        Counter.builder("fraud.fallback")
                .description("Transfers decided by the fail policy because fraud-service gave no answer")
                .tag("action", action)
                .register(registry)
                .increment();
    }

    /**
     * Runs the {@code SELECT ... FOR UPDATE} on accounts and records how long it took. That time is
     * almost all waiting for another transaction's lock: the query itself reads one or two rows by
     * primary key. {@code where} tells the callers apart ({@code transfer}, {@code posting}).
     * {@code mode} is {@code pessimistic} or {@code optimistic} (task 6.7.2): an optimistic transfer
     * reads without a lock, so its time here should be near zero; its waiting moves to the UPDATE.
     */
    public <T> T timeLockWait(String where, String mode, Supplier<T> lock) {
        Timer timer = Timer.builder("lock.wait")
                .description("Time spent getting the row locks on accounts")
                .tag("where", where)
                .tag("mode", mode)
                .publishPercentiles(0.5, 0.95, 0.99)
                .publishPercentileHistogram()
                .register(registry);
        return timer.record(lock);
    }
}
