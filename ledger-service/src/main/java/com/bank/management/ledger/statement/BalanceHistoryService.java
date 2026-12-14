package com.bank.management.ledger.statement;

import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.web.BankDateRange;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The balance at the end of each bank day (DESIGN §8.3, task 7B.6), for the dashboard's chart.
 *
 * <p><b>Read from the postings, never stored.</b> Each posting keeps the balance right after
 * it ({@code balance_after}, §4), so a day's closing balance is the {@code balance_after} of
 * that day's last posting: a lookup, not a sum. "Last" uses the statement's own order
 * ({@code created_at}, then {@code id}), so the chart and the statement always agree.
 *
 * <p><b>Why group by UTC hour and not by day in SQL?</b> The database stores UTC, and a
 * Casablanca day in SQL needs {@code CONVERT_TZ}, which needs MySQL's time-zone tables (empty
 * on a fresh install; and Java's time-zone data is the one we keep up to date, §3 rule 7).
 * Casablanca is always a whole number of hours from UTC, so every UTC hour lies inside one
 * local day. SQL keeps the last posting of each hour (at most 24 rows a day, whatever the
 * account's traffic); Java puts each hour into its day. Same idea as AdminStatsService.
 */
@Service
public class BalanceHistoryService {
    static final int DEFAULT_DAYS = 90;
    static final int MAX_DAYS = 366;

    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyy-MM-dd HH");

    /**
     * One statement, two parts:
     * <ol>
     *   <li>{@code opening}: the balance just before the first day (the last earlier posting),
     *       carried into the first days if they have no posting;
     *   <li>{@code hours}: the window's postings grouped by UTC hour, keeping each hour's
     *       latest {@code created_at}; then, per hour, the posting at that moment with the
     *       highest id (two postings can share a moment: the statement puts the higher id last)
     *       gives the {@code balance_after}.
     * </ol>
     * Why in two steps: the index {@code idx_account_time (account_id, created_at)} also holds
     * each row's id, so the grouping reads the index alone (a "covering" scan) and touches no
     * table row; only the few last postings (at most 24 a day) are then read in full. Measured
     * on demo account 810 (15,513 postings in the window): about 50 ms in MySQL, against about
     * 230 ms for one ROW_NUMBER() query that had to read every row to get its balance_after.
     */
    private static final String QUERY = """
            SELECT NULL AS utc_hour, balance_after
            FROM (SELECT balance_after FROM postings
                  WHERE account_id = ? AND created_at < ?
                  ORDER BY created_at DESC, id DESC
                  LIMIT 1) AS opening
            UNION ALL
            SELECT hours.utc_hour, last_posting.balance_after
            FROM (SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H') AS utc_hour, MAX(created_at) AS last_at
                  FROM postings
                  WHERE account_id = ? AND created_at >= ? AND created_at < ?
                  GROUP BY utc_hour) AS hours
            JOIN postings last_posting
              ON last_posting.id = (SELECT MAX(same_time.id) FROM postings same_time
                                    WHERE same_time.account_id = ? AND same_time.created_at = hours.last_at)
            ORDER BY utc_hour
            """;

    private final StatementService statementService;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final ZoneId businessZone;

    public BalanceHistoryService(
            StatementService statementService,
            JdbcTemplate jdbcTemplate,
            Clock clock,
            @Value("${banking.business-time-zone}") String businessZone) {
        this.statementService = statementService;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.businessZone = ZoneId.of(businessZone);
    }

    /** The last {@code days} bank days, today included. Owner or staff, others get 404. */
    @Transactional(readOnly = true)
    public BalanceHistory history(long accountId, CurrentUser currentUser, int days) {
        LedgerAccount account = statementService.requireCanRead(accountId, currentUser);

        LocalDate today = LocalDate.now(clock.withZone(businessZone));
        LocalDate opened = account.getOpenedAt().atZone(businessZone).toLocalDate();
        LocalDate first = today.minusDays(days - 1L);
        if (opened.isAfter(first)) {
            first = opened;
        }
        BankDateRange range = BankDateRange.of(first, today, businessZone);

        BigDecimal[] opening = {new BigDecimal("0.00")}; // no earlier posting: the account was empty
        Map<LocalDate, BigDecimal> closing = new TreeMap<>();
        jdbcTemplate.query(
                QUERY,
                row -> {
                    String hour = row.getString("utc_hour");
                    BigDecimal balance = row.getBigDecimal("balance_after");
                    if (hour == null) {
                        opening[0] = balance;
                    } else {
                        // Rows come oldest hour first, so the day keeps its last hour's value.
                        closing.put(dayOf(hour), balance);
                    }
                },
                accountId,
                Timestamp.from(range.start()),
                accountId,
                Timestamp.from(range.start()),
                Timestamp.from(range.end()),
                accountId);

        List<BalanceHistory.Day> result = new ArrayList<>();
        BigDecimal balance = opening[0];
        for (LocalDate day = first; !day.isAfter(today); day = day.plusDays(1)) {
            balance = closing.getOrDefault(day, balance); // no posting that day: unchanged
            result.add(new BalanceHistory.Day(day, balance));
        }
        return new BalanceHistory(accountId, account.getCurrency(), result);
    }

    private LocalDate dayOf(String utcHour) {
        return LocalDateTime.parse(utcHour, HOUR)
                .atOffset(ZoneOffset.UTC)
                .atZoneSameInstant(businessZone)
                .toLocalDate();
    }
}
