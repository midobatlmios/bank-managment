package com.bank.management.fraud.rule;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@link FraudHistory} from fraud's own tables. Each query uses an index from V1, so it stays fast
 * however many rows pile up: the pre-check has 300 ms in total.
 *
 * <p>{@code check_requests} is filled by the pre-check itself (task 5.3) and {@code transfer_outcomes}
 * by the ledger's events (task 5.4).
 */
public class JdbcFraudHistory implements FraudHistory {
    private final JdbcTemplate jdbcTemplate;

    public JdbcFraudHistory(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Index {@code idx_check_requests_account_time}. */
    @Override
    public int countChecksSince(long fromAccountId, Instant since) {
        return count(
                "SELECT COUNT(*) FROM check_requests WHERE from_account_id = ? AND created_at >= ?",
                fromAccountId, Timestamp.from(since));
    }

    /** Index {@code idx_transfer_outcomes_pair}. EXISTS stops at the first row found. */
    @Override
    public boolean hasCompletedTransfer(long fromAccountId, long toAccountId) {
        Boolean found = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS (SELECT 1 FROM transfer_outcomes
                               WHERE from_account_id = ? AND to_account_id = ? AND status = 'COMPLETED')
                """,
                Boolean.class, fromAccountId, toAccountId);
        return Boolean.TRUE.equals(found);
    }

    /**
     * Index {@code idx_transfer_outcomes_account_time}. A customer cancelling their own held transfer
     * is published as FAILED with code CANCELLED: their choice, not a refusal, so it doesn't count.
     */
    @Override
    public int countFailuresSince(long fromAccountId, Instant since) {
        return count(
                """
                SELECT COUNT(*) FROM transfer_outcomes
                WHERE from_account_id = ? AND status IN ('FAILED', 'REJECTED') AND occurred_at >= ?
                  AND (failure_code IS NULL OR failure_code <> 'CANCELLED')
                """,
                fromAccountId, Timestamp.from(since));
    }

    private int count(String sql, Object... arguments) {
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, arguments);
        return count == null ? 0 : count;
    }
}
