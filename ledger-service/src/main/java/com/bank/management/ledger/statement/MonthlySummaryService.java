package com.bank.management.ledger.statement;

import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.account.LedgerAccount;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Money in and out per calendar month (DESIGN §8.3, task 7B.7), for the dashboard's bars.
 *
 * <p><b>One grouped query.</b> The months' first instants are computed here, in Java, in the
 * bank's zone (a Casablanca month starts at local midnight, which is not UTC midnight), and
 * passed to SQL as parameters. SQL then only compares {@code created_at} with them:
 * {@code CASE WHEN created_at < start of month 2 THEN 0 WHEN ... < start of month 3 THEN 1 ...}
 * gives each posting its month number, and {@code GROUP BY} adds each month up. So no
 * {@code CONVERT_TZ} (empty time-zone tables on a fresh MySQL) and at most 24 rows back.
 *
 * <p>Credits are money in, debits money out: a customer account is money the bank owes, so a
 * credit raises its balance (§4). A reversal is just more postings in the opposite direction,
 * so it counts in the month it was made, as on the statement.
 */
@Service
public class MonthlySummaryService {
    static final int DEFAULT_MONTHS = 12;
    static final int MAX_MONTHS = 24;

    private static final BigDecimal NOTHING = new BigDecimal("0.00");

    private final StatementService statementService;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final ZoneId businessZone;

    public MonthlySummaryService(
            StatementService statementService,
            JdbcTemplate jdbcTemplate,
            Clock clock,
            @Value("${banking.business-time-zone}") String businessZone) {
        this.statementService = statementService;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.businessZone = ZoneId.of(businessZone);
    }

    /** The last {@code months} calendar months, this one included. Owner or staff, others 404. */
    @Transactional(readOnly = true)
    public MonthlySummary summary(long accountId, CurrentUser currentUser, int months) {
        LedgerAccount account = statementService.requireCanRead(accountId, currentUser);

        YearMonth thisMonth = YearMonth.now(clock.withZone(businessZone));
        YearMonth first = thisMonth.minusMonths(months - 1L);

        // starts[i] = first instant of month i; starts[months] = first instant after the window.
        Instant[] starts = new Instant[months + 1];
        for (int i = 0; i <= months; i++) {
            starts[i] = first.plusMonths(i).atDay(1).atStartOfDay(businessZone).toInstant();
        }

        StringBuilder monthNumber = new StringBuilder("CASE");
        List<Object> parameters = new ArrayList<>();
        for (int i = 1; i < months; i++) {
            monthNumber.append(" WHEN created_at < ? THEN ").append(i - 1);
            parameters.add(Timestamp.from(starts[i]));
        }
        monthNumber.append(" ELSE ").append(months - 1).append(" END");
        String monthOf = months == 1 ? "0" : monthNumber.toString(); // one month: no CASE needed
        parameters.add(accountId);
        parameters.add(Timestamp.from(starts[0]));
        parameters.add(Timestamp.from(starts[months]));

        // Only numbers are written into the SQL text (the month numbers); every value comes
        // in as a ? parameter.
        String sql = "SELECT " + monthOf + " AS month_number,"
                + " SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE 0 END) AS money_in,"
                + " SUM(CASE WHEN direction = 'DEBIT' THEN amount ELSE 0 END) AS money_out,"
                + " COUNT(*) AS postings"
                + " FROM postings"
                + " WHERE account_id = ? AND created_at >= ? AND created_at < ?"
                + " GROUP BY month_number";

        MonthlySummary.Month[] result = new MonthlySummary.Month[months];
        for (int i = 0; i < months; i++) {
            result[i] = new MonthlySummary.Month(first.plusMonths(i), NOTHING, NOTHING, 0); // zero-filled
        }
        jdbcTemplate.query(
                sql,
                row -> {
                    int i = row.getInt("month_number");
                    result[i] = new MonthlySummary.Month(
                            first.plusMonths(i),
                            row.getBigDecimal("money_in"),
                            row.getBigDecimal("money_out"),
                            row.getLong("postings"));
                },
                parameters.toArray());
        return new MonthlySummary(accountId, account.getCurrency(), List.of(result));
    }
}
