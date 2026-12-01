package com.bank.management.ledger.jobs;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * DESIGN §8.6, every day at 04:00: delete expired idempotency records, and outbox rows that
 * were SENT more than 7 days ago. PENDING and FAILED outbox rows are never deleted: they still
 * need publishing, or a person needs to look at them.
 *
 * <p><b>Why batches of {@value #BATCH_SIZE}.</b> One big {@code DELETE} would be one big
 * transaction: it would lock many rows for a long time and fill the undo log. Each batch is
 * its own short statement (JdbcTemplate outside a transaction commits each one), and the loop
 * stops when a batch deletes fewer rows than it could.
 *
 * <p>Running it twice changes nothing more: the second run finds nothing old enough.
 */
@Component
public class CleanupJob {
    static final int BATCH_SIZE = 1_000;
    static final Duration SENT_OUTBOX_KEPT_FOR = Duration.ofDays(7);

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public CleanupJob(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    public record Result(int idempotencyRecordsDeleted, int outboxEventsDeleted) {
    }

    public Result run() {
        Instant now = Instant.now(clock);
        int idempotency = deleteInBatches(
                "DELETE FROM idempotency_records WHERE expires_at <= ? LIMIT " + BATCH_SIZE,
                Timestamp.from(now));
        int outbox = deleteInBatches(
                "DELETE FROM outbox_events WHERE status = 'SENT' AND sent_at < ? LIMIT " + BATCH_SIZE,
                Timestamp.from(now.minus(SENT_OUTBOX_KEPT_FOR)));
        return new Result(idempotency, outbox);
    }

    private int deleteInBatches(String sql, Timestamp cutoff) {
        int total = 0;
        int deleted;
        do {
            deleted = jdbcTemplate.update(sql, cutoff);
            total += deleted;
        } while (deleted == BATCH_SIZE);
        return total;
    }
}
