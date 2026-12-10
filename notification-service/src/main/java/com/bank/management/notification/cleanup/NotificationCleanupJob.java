package com.bank.management.notification.cleanup;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.sql.Timestamp;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Deletes notifications older than 90 days (DESIGN §10, task 4.13). {@code ScheduledJobs} runs it
 * every night; tests call {@link #run()} directly.
 *
 * <p><b>In batches of 1,000, each in its own short transaction.</b> One {@code DELETE} for a
 * million rows would be one huge transaction: it locks every row it deletes until the end (and an
 * inbox page or a new notification may wait behind it), and an undo log that big is slow to roll
 * back if anything fails. With batches, each transaction is short, and a run that stops halfway has
 * still finished its batches; the next night continues.
 *
 * <p>No {@code @Transactional} here on purpose: each {@code jdbcTemplate.update} then commits by
 * itself (auto-commit), which is exactly one transaction per batch.
 *
 * <p>The cut-off is computed <b>once</b> per run: rows that turn 90 days old during the run wait for
 * the next night, so the loop always ends.
 *
 * <p>Their {@code email_deliveries} go with them ({@code ON DELETE CASCADE}). Read or not, in-app or
 * email-only: after 90 days, all go.
 */
@Component
public class NotificationCleanupJob {
    static final Duration KEEP_FOR = Duration.ofDays(90);
    static final int BATCH_SIZE = 1_000;

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public NotificationCleanupJob(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    /** @return how many notifications were deleted */
    public int run() {
        Timestamp cutOff = Timestamp.from(Instant.now(clock).minus(KEEP_FOR));
        int total = 0;
        int deleted;
        do {
            // The index on created_at finds the old rows without reading the whole table.
            deleted = jdbcTemplate.update(
                    "DELETE FROM notifications WHERE created_at < ? ORDER BY created_at, id LIMIT " + BATCH_SIZE,
                    cutOff);
            total += deleted;
        } while (deleted == BATCH_SIZE);
        return total;
    }
}
