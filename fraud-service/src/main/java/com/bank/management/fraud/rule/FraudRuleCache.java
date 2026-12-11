package com.bank.management.fraud.rule;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * The enabled rules, kept in memory for 60 seconds (DESIGN §9).
 *
 * <p><b>Why a cache:</b> every transfer runs the pre-check, which must answer in under 300 ms. Rules
 * change maybe once a month, so reading them from MySQL on every check is wasted work.
 *
 * <p><b>Why 60 seconds and also {@link #evict()}:</b> when an admin changes a rule on this instance,
 * the rules API (task 5.6) calls {@code evict()} and the change applies to the very next check. A
 * second instance doesn't hear about it, but its copy expires within a minute. A minute of the old
 * rule is acceptable; never seeing the change would not be.
 *
 * <p><b>Why written by hand</b> instead of Spring's cache: the expiry follows the service's
 * {@link Clock}, so a test moves the clock 61 s forward instead of sleeping. It is also tiny.
 *
 * <p>Thread safety: the cached copy is one immutable object behind a {@code volatile} field. Two
 * requests that find it expired at the same moment may both reload; that costs a query, nothing worse.
 *
 * <p><b>A load that overlaps a change is not kept</b> (task 5.6). A check may start reading the rules,
 * an admin's change commits and empties the cache, and only then the check stores what it read: the
 * <i>old</i> rules, for 60 s. So every copy remembers how many evictions had happened when its load
 * began; if {@link #evict()} ran since, the copy is out of date and the next check reads again. A
 * counter instead of a lock: checks never wait for each other.
 */
public class FraudRuleCache {
    public static final Duration TIME_TO_LIVE = Duration.ofSeconds(60);

    private final Supplier<List<FraudRule>> loader;
    private final Clock clock;
    private final AtomicLong evictions = new AtomicLong();

    private volatile Snapshot snapshot;

    public FraudRuleCache(Supplier<List<FraudRule>> loader, Clock clock) {
        this.loader = loader;
        this.clock = clock;
    }

    /** The enabled rules: from memory if loaded less than 60 s ago, else from the database. */
    public List<FraudRule> rules() {
        Instant now = clock.instant();
        Snapshot current = snapshot;
        if (current == null
                || current.evictions() != evictions.get()
                || !now.isBefore(current.loadedAt().plus(TIME_TO_LIVE))) {
            // Read the counter BEFORE loading: an eviction during the load then marks this copy old.
            long evictionsBeforeLoad = evictions.get();
            current = new Snapshot(List.copyOf(loader.get()), now, evictionsBeforeLoad);
            snapshot = current;
        }
        return current.rules();
    }

    /**
     * Forget the copy: the next check reads the rules again. Call it after any rule change, once the
     * change is committed (before, the next check could read the old row again).
     */
    public void evict() {
        evictions.incrementAndGet();
        snapshot = null;
    }

    private record Snapshot(List<FraudRule> rules, Instant loadedAt, long evictions) {
    }
}
