package com.bank.management.ledger.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.test.TestAccounts;
import com.bank.management.ledger.test.TestClock;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 2.10, the daily balance snapshot (DESIGN §8.6). Times are written as Casablanca wall
 * clock times, the bank's day, and turned into instants for the {@link TestClock}.
 *
 * <p>Every test uses its own new accounts and checks only their rows: other tests in the
 * class (random order) create accounts too, and the job snapshots every account.
 */
@SpringBootTest
@ActiveProfiles("test")
class DailyBalanceSnapshotJobTest {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");
    /** A plain March day: Morocco is on UTC+1 (no Ramadan time change around it). */
    private static final LocalDate D = LocalDate.of(2030, 3, 12);

    @Autowired
    private DailyBalanceSnapshotJob job;

    @Autowired
    private TestAccounts testAccounts;

    @Autowired
    private TestClock clock;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * "Done when": a posting 1 ms before midnight counts for day D, a posting exactly at
     * midnight belongs to D+1. At 00:05 the account's balance already includes the 00:00
     * posting, which is exactly why the job must not copy the current balance.
     */
    @Test
    void postingsJustBeforeAndJustAfterMidnightLandOnTheRightDay() {
        at(D, "10:00");
        LedgerAccount account = testAccounts.aCustomerAccount().withBalance("30.00").create();
        at(D, "23:59:59.999");
        testAccounts.deposit(account, "70.00");
        at(D.plusDays(1), "00:00");
        testAccounts.deposit(account, "50.00");

        at(D.plusDays(1), "00:05");
        job.run();

        assertEquals(Map.of(D, "100.00"), snapshots(account), "D closes at 100.00, not at 150.00; D+1 isn't over");
        assertEquals("150.00", balance(account), "the live balance already has the 00:00 deposit");

        at(D.plusDays(2), "00:05");
        job.run();
        assertEquals(Map.of(D, "100.00", D.plusDays(1), "150.00"), snapshots(account));
    }

    /**
     * The same midnight, but the job missed that night: one run fills D and D+1 together. Now
     * the midnight split happens inside the job's day loop, not at the edge of its SQL query,
     * so this is the test that guards the loop's "before midnight" check.
     */
    @Test
    void midnightSplitAlsoHoldsWhenOneRunFillsSeveralDays() {
        at(D, "10:00");
        LedgerAccount account = testAccounts.aCustomerAccount().withBalance("30.00").create();
        at(D, "23:59:59.999");
        testAccounts.deposit(account, "70.00");
        at(D.plusDays(1), "00:00");
        testAccounts.deposit(account, "50.00");

        at(D.plusDays(2), "00:05");
        job.run();

        assertEquals(Map.of(D, "100.00", D.plusDays(1), "150.00"), snapshots(account));
    }

    /** Days without postings carry the previous closing balance; missed nights are filled in. */
    @Test
    void missingDaysAreBackfilledWithTheRightBalance() {
        at(D.minusDays(3), "10:00");
        LedgerAccount account = testAccounts.aCustomerAccount().withBalance("30.00").create();
        at(D.minusDays(1), "12:00");
        testAccounts.withdraw(account, "10.00");

        // The job did not run for days: the first run after that fills every missing day.
        at(D.plusDays(1), "00:05");
        job.run();

        Map<LocalDate, String> expected = new LinkedHashMap<>();
        expected.put(D.minusDays(3), "30.00"); // opening day: the deposit
        expected.put(D.minusDays(2), "30.00"); // no posting: carried
        expected.put(D.minusDays(1), "20.00"); // the withdrawal
        expected.put(D, "20.00");              // no posting: carried
        assertEquals(expected, snapshots(account));
    }

    /** "Twice changes nothing": the second run on the same night finds no missing day. */
    @Test
    void runningTwiceAddsNothing() {
        at(D.minusDays(1), "09:00");
        LedgerAccount account = testAccounts.aCustomerAccount().withBalance("42.00").create();
        at(D, "00:05");

        job.run();
        Map<LocalDate, String> afterFirst = snapshots(account);
        int secondRun = job.run();

        assertEquals(0, secondRun);
        assertEquals(afterFirst, snapshots(account));
        assertEquals(Map.of(D.minusDays(1), "42.00"), afterFirst);
    }

    /** An account opened today has no finished day yet; a closed one stops at its closing day. */
    @Test
    void newAndClosedAccounts() {
        at(D.minusDays(3), "10:00");
        LedgerAccount closed = testAccounts.aCustomerAccount().create();
        // Closed (balance 0) on D-2 in the afternoon. Set by SQL: closing rules aren't the point here.
        jdbcTemplate.update("UPDATE ledger_accounts SET status = 'CLOSED', closed_at = ? WHERE id = ?",
                java.sql.Timestamp.from(instant(D.minusDays(2), "15:00")), closed.getId());
        at(D, "08:00");
        LedgerAccount openedToday = testAccounts.aCustomerAccount().withBalance("5.00").create();

        at(D, "09:00");
        job.run();

        assertEquals(Map.of(D.minusDays(3), "0.00", D.minusDays(2), "0.00"), snapshots(closed),
                "snapshots up to and including the closing day, none after");
        assertEquals(Map.of(), snapshots(openedToday), "today isn't over");
    }

    @Test
    void systemAccountsGetNoSnapshot() {
        at(D, "10:00");
        testAccounts.aCustomerAccount().withBalance("1.00").create();
        at(D.plusDays(1), "00:05");

        job.run();

        assertEquals(0, jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) FROM daily_balances d JOIN ledger_accounts a ON a.id = d.account_id
                WHERE a.kind = 'SYSTEM'
                """,
                Integer.class), "system accounts have no cached balance (§4), so no snapshot either");
    }

    // ----- helpers -----

    private void at(LocalDate day, String time) {
        clock.pinAt(instant(day, time));
    }

    private static Instant instant(LocalDate day, String time) {
        return LocalDateTime.of(day, java.time.LocalTime.parse(time)).atZone(CASABLANCA).toInstant();
    }

    /** Date → closing balance as text (so 100.00 and 100.0 can't be mixed up), in date order. */
    private Map<LocalDate, String> snapshots(LedgerAccount account) {
        Map<LocalDate, String> result = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT balance_date, closing_balance FROM daily_balances WHERE account_id = ? ORDER BY balance_date",
                row -> {
                    Date date = row.getDate("balance_date");
                    BigDecimal value = row.getBigDecimal("closing_balance");
                    result.put(date.toLocalDate(), value.toPlainString());
                },
                account.getId());
        return result;
    }

    private String balance(LedgerAccount account) {
        return jdbcTemplate.queryForObject(
                "SELECT balance FROM ledger_accounts WHERE id = ?", BigDecimal.class, account.getId())
                .toPlainString();
    }
}
