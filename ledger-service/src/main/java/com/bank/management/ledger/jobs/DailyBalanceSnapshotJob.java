package com.bank.management.ledger.jobs;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * DESIGN §8.6, every day at 00:05: each customer account's <b>closing balance</b> for every
 * finished bank day that has no row yet in {@code daily_balances}. Monthly interest (§8.6) is
 * computed from these rows, so each one must be the balance at that day's midnight, exactly.
 *
 * <p><b>Why not just copy the current balance?</b> At 00:05 the balance may already include a
 * transfer made at 00:01: that money arrived <i>today</i>, not yesterday. So the closing balance
 * is read from the postings: the {@code balance_after} of the last posting before midnight.
 * Each posting stores the balance right after it (§4), which makes this a lookup, not a sum.
 *
 * <p><b>Why "missing days" and not just "yesterday"?</b> If the job didn't run one night
 * (server down, deploy), the next run fills the gap the same way. And a second run on the same
 * night finds nothing missing, so running it twice adds nothing.
 */
@Component
public class DailyBalanceSnapshotJob {
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final ZoneId businessZone;

    public DailyBalanceSnapshotJob(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            Clock clock,
            @Value("${banking.business-time-zone}") String businessZone) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
        this.businessZone = ZoneId.of(businessZone);
    }

    /** An account that needs at least one snapshot, and from which day. */
    private record Pending(long accountId, LocalDate firstDay, LocalDate lastDay) {
    }

    private record PostingBalance(Instant createdAt, BigDecimal balanceAfter) {
    }

    /** @return how many daily rows this run wrote */
    public int run() {
        LocalDate yesterday = LocalDate.now(clock.withZone(businessZone)).minusDays(1);
        int written = 0;
        for (Pending pending : accountsMissingDays(yesterday)) {
            written += transactionTemplate.execute(status -> snapshot(pending));
        }
        return written;
    }

    /**
     * Customer accounts opened before the end of yesterday whose last snapshot (if any) is
     * older than yesterday. Closed accounts stop at their closing day.
     */
    private List<Pending> accountsMissingDays(LocalDate yesterday) {
        List<Pending> result = new ArrayList<>();
        jdbcTemplate.query(
                """
                SELECT a.id, a.opened_at, a.closed_at, MAX(d.balance_date) AS last_date
                FROM ledger_accounts a
                LEFT JOIN daily_balances d ON d.account_id = a.id
                WHERE a.kind = 'CUSTOMER' AND a.opened_at < ?
                GROUP BY a.id, a.opened_at, a.closed_at
                ORDER BY a.id
                """,
                row -> {
                    Date lastDate = row.getDate("last_date");
                    LocalDate firstDay = lastDate != null
                            ? lastDate.toLocalDate().plusDays(1)
                            : localDay(row.getTimestamp("opened_at").toInstant());
                    Timestamp closedAt = row.getTimestamp("closed_at");
                    LocalDate lastDay = closedAt == null || localDay(closedAt.toInstant()).isAfter(yesterday)
                            ? yesterday
                            : localDay(closedAt.toInstant());
                    if (!firstDay.isAfter(lastDay)) {
                        result.add(new Pending(row.getLong("id"), firstDay, lastDay));
                    }
                },
                Timestamp.from(startOf(yesterday.plusDays(1))));
        return result;
    }

    /** Writes one row per missing day for one account, in one transaction. */
    private int snapshot(Pending pending) {
        Instant from = startOf(pending.firstDay());
        Instant to = startOf(pending.lastDay().plusDays(1));
        BigDecimal carried = balanceBefore(pending.accountId(), pending.firstDay(), from);
        List<PostingBalance> postings = jdbcTemplate.query(
                """
                SELECT created_at, balance_after FROM postings
                WHERE account_id = ? AND created_at >= ? AND created_at < ?
                ORDER BY created_at, id
                """,
                (row, rowNumber) -> new PostingBalance(
                        row.getTimestamp("created_at").toInstant(), row.getBigDecimal("balance_after")),
                pending.accountId(), Timestamp.from(from), Timestamp.from(to));

        List<Object[]> rows = new ArrayList<>();
        int next = 0;
        for (LocalDate day = pending.firstDay(); !day.isAfter(pending.lastDay()); day = day.plusDays(1)) {
            Instant midnight = startOf(day.plusDays(1));
            // Every posting before this day's midnight moves the closing balance; the last one wins.
            while (next < postings.size() && postings.get(next).createdAt().isBefore(midnight)) {
                carried = postings.get(next).balanceAfter();
                next++;
            }
            rows.add(new Object[] {pending.accountId(), Date.valueOf(day), carried});
        }
        jdbcTemplate.batchUpdate(
                """
                INSERT INTO daily_balances (account_id, balance_date, closing_balance) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE closing_balance = closing_balance
                """,
                rows);
        return rows.size();
    }

    /**
     * The balance at the start of {@code firstDay}: yesterday's snapshot if there is one, else
     * the last posting before that moment, else 0 (a new account).
     */
    private BigDecimal balanceBefore(long accountId, LocalDate firstDay, Instant start) {
        List<BigDecimal> snapshot = jdbcTemplate.queryForList(
                "SELECT closing_balance FROM daily_balances WHERE account_id = ? AND balance_date = ?",
                BigDecimal.class, accountId, Date.valueOf(firstDay.minusDays(1)));
        if (!snapshot.isEmpty()) {
            return snapshot.get(0);
        }
        List<BigDecimal> lastPosting = jdbcTemplate.queryForList(
                """
                SELECT balance_after FROM postings
                WHERE account_id = ? AND created_at < ?
                ORDER BY created_at DESC, id DESC
                LIMIT 1
                """,
                BigDecimal.class, accountId, Timestamp.from(start));
        return lastPosting.isEmpty() ? BigDecimal.ZERO.setScale(2) : lastPosting.get(0);
    }

    private LocalDate localDay(Instant instant) {
        return instant.atZone(businessZone).toLocalDate();
    }

    private Instant startOf(LocalDate day) {
        return day.atStartOfDay(businessZone).toInstant();
    }
}
