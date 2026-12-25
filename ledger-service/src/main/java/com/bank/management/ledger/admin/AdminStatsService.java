package com.bank.management.ledger.admin;

import com.bank.management.ledger.web.BankDateRange;
import java.time.Clock;
import java.math.BigDecimal;
import java.sql.Timestamp;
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
 * Admin statistics. These are reports (counting and summing across tables), so they are
 * plain SQL: it says exactly what is computed, and the database does the adding.
 */
@Service
public class AdminStatsService {
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyy-MM-dd HH");

    private final JdbcTemplate jdbcTemplate;
    private final ZoneId businessZone;
    private final Clock clock;

    public AdminStatsService(
            JdbcTemplate jdbcTemplate,
            @Value("${banking.business-time-zone}") String businessZone,
            Clock clock) {
        this.clock = clock;
        this.jdbcTemplate = jdbcTemplate;
        this.businessZone = ZoneId.of(businessZone);
    }

    /** {@code days} = how many bank days of volume, ending today (1 = today only). */
    @Transactional(readOnly = true)
    public AdminStats stats(int days) {
        LocalDate to = LocalDate.now(clock.withZone(businessZone));
        LocalDate from = to.minusDays(days - 1L);
        return new AdminStats(
                from,
                to,
                accountsByProductAndStatus(),
                transfersByStatus(),
                volumePerDay(from, to));
    }

    private List<AdminStats.AccountCount> accountsByProductAndStatus() {
        return jdbcTemplate.query(
                """
                SELECT p.code, a.status, COUNT(*) AS accounts
                FROM ledger_accounts a
                JOIN account_products p ON p.id = a.product_id
                WHERE a.kind = 'CUSTOMER'
                GROUP BY p.code, a.status
                ORDER BY p.code, a.status
                """,
                (row, rowNumber) -> new AdminStats.AccountCount(
                        row.getString("code"), row.getString("status"), row.getLong("accounts")));
    }

    /**
     * About the hint, here and in {@link #volumePerDay}: both need the amount of every transfer, so
     * the table is best read straight through. Left alone, MySQL walks the small index on status
     * instead and fetches each row one by one: twice as slow (DESIGN §15, task 7B.11).
     */
    private List<AdminStats.TransferTotal> transfersByStatus() {
        return jdbcTemplate.query(
                """
                SELECT /*+ NO_INDEX(transfers idx_status_hold) */
                       status, COUNT(*) AS transfers, COALESCE(SUM(amount), 0) AS total
                FROM transfers
                GROUP BY status
                ORDER BY status
                """,
                (row, rowNumber) -> new AdminStats.TransferTotal(
                        row.getString("status"), row.getLong("transfers"), row.getBigDecimal("total")));
    }

    /**
     * COMPLETED transfers per bank day, counted by {@code completed_at} (when the money moved;
     * a held transfer may complete days after it was created).
     *
     * <p>How the Casablanca day is found: the database stores UTC, and grouping by a local day
     * in SQL needs {@code CONVERT_TZ}, which needs MySQL's time-zone tables (empty on a fresh
     * install). Casablanca is always a whole number of hours from UTC, so we let SQL group by
     * UTC <em>hour</em> (at most 24 rows per day), then put each hour into its local day here.
     */
    private List<AdminStats.DailyVolume> volumePerDay(LocalDate from, LocalDate to) {
        BankDateRange range = BankDateRange.of(from, to, businessZone);
        Map<LocalDate, long[]> counts = new TreeMap<>();
        Map<LocalDate, BigDecimal> amounts = new TreeMap<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            counts.put(day, new long[] {0});
            amounts.put(day, BigDecimal.ZERO);
        }

        jdbcTemplate.query(
                """
                SELECT /*+ NO_INDEX(transfers idx_status_hold) */
                       DATE_FORMAT(completed_at, '%Y-%m-%d %H') AS utc_hour,
                       COUNT(*) AS transfers,
                       SUM(amount) AS total
                FROM transfers
                WHERE status = 'COMPLETED'
                  AND completed_at >= ? AND completed_at < ?
                GROUP BY utc_hour
                """,
                row -> {
                    LocalDate day = LocalDateTime.parse(row.getString("utc_hour"), HOUR)
                            .atOffset(ZoneOffset.UTC)
                            .atZoneSameInstant(businessZone)
                            .toLocalDate();
                    counts.get(day)[0] += row.getLong("transfers");
                    amounts.merge(day, row.getBigDecimal("total"), BigDecimal::add);
                },
                Timestamp.from(range.start()),
                Timestamp.from(range.end()));

        List<AdminStats.DailyVolume> volume = new ArrayList<>();
        counts.forEach((day, count) -> volume.add(new AdminStats.DailyVolume(day, count[0], amounts.get(day))));
        return volume;
    }
}
