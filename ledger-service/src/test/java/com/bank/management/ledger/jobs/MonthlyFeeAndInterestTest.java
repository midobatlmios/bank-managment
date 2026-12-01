package com.bank.management.ledger.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.test.TestAccounts;
import com.bank.management.ledger.test.TestClock;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 2.11 (DESIGN §8.6). The jobs run "on April 1st 2030" (pinned {@link TestClock}) and handle
 * March 2030. Seeded products: CURRENT charges 20.00 a month and pays no interest; SAVINGS
 * charges nothing and pays 2% a year.
 *
 * <p>The jobs touch every account in the database, and other tests in this class (random order)
 * create accounts too, so each test checks only its own accounts.
 */
@SpringBootTest
@ActiveProfiles("test")
class MonthlyFeeAndInterestTest {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");
    private static final YearMonth MARCH = YearMonth.of(2030, 3);
    private static final LocalDate APRIL_1 = LocalDate.of(2030, 4, 1);

    @Autowired
    private MonthlyFeeJob feeJob;

    @Autowired
    private MonthlyInterestJob interestJob;

    @Autowired
    private TestAccounts testAccounts;

    @Autowired
    private TestClock clock;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ----- fee -----

    /** "Done when": the fee is charged once, even if the job runs twice. */
    @Test
    void feeIsChargedOnceEvenIfTheJobRunsTwice() {
        at(MARCH.atDay(5), "10:00");
        LedgerAccount account = aCurrentAccount("100.00", null);

        at(APRIL_1, "02:00");
        feeJob.run();
        feeJob.run();

        assertBalance(account, "80.00");
        assertEquals(List.of("20.00"), feeAmounts(account), "one FEE entry, 20.00");
        assertEquals(account.getId() + ":2030-03", jdbcTemplate.queryForObject(
                "SELECT e.source_ref FROM journal_entries e JOIN postings p ON p.entry_id = e.id "
                        + "WHERE e.source = 'MONTHLY_FEE' AND p.account_id = ?",
                String.class, account.getId()));
    }

    /** "Done when": a waived fee. 10.00 and no overdraft can't pay 20.00. */
    @Test
    void feeThatCannotBePaidIsWaivedAndTheWaiverIsFinal() {
        at(MARCH.atDay(5), "10:00");
        LedgerAccount account = aCurrentAccount("10.00", "0.00");

        at(APRIL_1, "02:00");
        feeJob.run();

        assertBalance(account, "10.00");
        assertEquals(List.of(), feeAmounts(account));
        assertEquals(Map.of("fee_month", "2030-03", "reason", "INSUFFICIENT_FUNDS"), waiver(account));

        // Money arrives later the same day and the job runs again: the waiver stands.
        at(APRIL_1, "09:00");
        testAccounts.deposit(account, "500.00");
        feeJob.run();
        assertBalance(account, "510.00");
        assertEquals(List.of(), feeAmounts(account), "a waived fee is never charged afterwards");
    }

    /** A freeze blocks debits, so a frozen account's fee is waived too. */
    @Test
    void frozenAccountFeeIsWaived() {
        at(MARCH.atDay(5), "10:00");
        LedgerAccount account = aCurrentAccount("100.00", null);
        jdbcTemplate.update(
                "INSERT INTO account_freezes (account_id, type, reason, created_by, created_at) "
                        + "VALUES (?, 'MANUAL', 'Test freeze', 7, ?)",
                account.getId(), Timestamp.from(instant(MARCH.atDay(20), "12:00")));

        at(APRIL_1, "02:00");
        feeJob.run();

        assertBalance(account, "100.00");
        assertEquals("ACCOUNT_FROZEN", waiver(account).get("reason"));
    }

    /** An overdraft that still covers the fee is "affordable": PostingService decides, not the job. */
    @Test
    void feeMayUseTheOverdraft() {
        at(MARCH.atDay(5), "10:00");
        LedgerAccount account = aCurrentAccount("5.00", "1000.00");

        at(APRIL_1, "02:00");
        feeJob.run();

        assertBalance(account, "-15.00");
    }

    @Test
    void noFeeForSavingsOrForAnAccountOpenedAfterTheMonth() {
        at(MARCH.atDay(5), "10:00");
        LedgerAccount savings = aSavingsAccount("100.00");
        at(APRIL_1, "00:30");
        LedgerAccount openedInApril = aCurrentAccount("100.00", null);

        at(APRIL_1, "02:00");
        feeJob.run();

        assertBalance(savings, "100.00");
        assertBalance(openedInApril, "100.00");
    }

    @Test
    void aMonthThatHasNotEndedCannotBeCharged() {
        at(MARCH.atDay(31), "23:59");
        assertThrows(IllegalArgumentException.class, () -> feeJob.run(new BankMonth(MARCH, CASABLANCA)));
        assertThrows(IllegalArgumentException.class, () -> interestJob.run(new BankMonth(MARCH, CASABLANCA)));
    }

    // ----- interest -----

    /**
     * "Done when": interest on a known example, worked out by hand.
     * 10,000.00 on March 1-10, then 15,000.00 on March 11-31 (21 days):
     * Σ = 10,000 × 10 + 15,000 × 21 = 415,000; × 2 / 100 / 365 = 22.7397... → 22.74.
     */
    @Test
    void interestOnAKnownExample() {
        at(LocalDate.of(2030, 2, 27), "10:00");
        LedgerAccount account = aSavingsAccount("10000.00");
        at(MARCH.atDay(11), "09:00");
        testAccounts.deposit(account, "5000.00");

        at(APRIL_1, "02:30");
        interestJob.run();

        assertEquals(List.of("22.74"), interestAmounts(account));
        assertBalance(account, "15022.74");
    }

    /** Opened on March 20 with 3,650.00: 12 days × 3,650 × 2 / 36,500 = 2.40 exactly. */
    @Test
    void interestCountsOnlyTheDaysTheAccountWasOpen() {
        at(MARCH.atDay(20), "11:00");
        LedgerAccount account = aSavingsAccount("3650.00");

        at(APRIL_1, "02:30");
        interestJob.run();

        assertEquals(List.of("2.40"), interestAmounts(account));
    }

    @Test
    void interestIsPaidOnceEvenIfTheJobRunsTwice() {
        at(MARCH.atDay(1), "08:00");
        LedgerAccount account = aSavingsAccount("36500.00");

        at(APRIL_1, "02:30");
        interestJob.run();
        interestJob.run();

        // 36,500 × 31 days × 2 / 36,500 = 62.00
        assertEquals(List.of("62.00"), interestAmounts(account));
    }

    /** Interest only for accounts whose product pays some: CURRENT pays 0%, nothing is posted. */
    @Test
    void noInterestPostingForAZeroRateOrAZeroAmount() {
        at(MARCH.atDay(1), "08:00");
        LedgerAccount current = aCurrentAccount("10000.00", null);
        LedgerAccount emptySavings = aSavingsAccount(null);

        at(APRIL_1, "02:30");
        interestJob.run();

        assertEquals(List.of(), interestAmounts(current));
        assertEquals(List.of(), interestAmounts(emptySavings), "0.00 interest is not posted");
    }

    // ----- helpers -----

    private LedgerAccount aCurrentAccount(String balance, String overdraft) {
        TestAccounts.Builder builder = testAccounts.aCustomerAccount().ownedBy(newUserId()).withProduct("CURRENT");
        if (overdraft != null) {
            builder.withOverdraftLimit(overdraft);
        }
        if (balance != null) {
            builder.withBalance(balance);
        }
        return builder.create();
    }

    private LedgerAccount aSavingsAccount(String balance) {
        TestAccounts.Builder builder = testAccounts.aCustomerAccount().ownedBy(newUserId()).withProduct("SAVINGS");
        if (balance != null) {
            builder.withBalance(balance);
        }
        return builder.create();
    }

    private void at(LocalDate day, String time) {
        clock.pinAt(instant(day, time));
    }

    private static Instant instant(LocalDate day, String time) {
        return LocalDateTime.of(day, LocalTime.parse(time)).atZone(CASABLANCA).toInstant();
    }

    private List<String> feeAmounts(LedgerAccount account) {
        return amountsFrom(account, "MONTHLY_FEE");
    }

    private List<String> interestAmounts(LedgerAccount account) {
        return amountsFrom(account, "MONTHLY_INTEREST");
    }

    private List<String> amountsFrom(LedgerAccount account, String source) {
        return jdbcTemplate.queryForList(
                        """
                        SELECT p.amount FROM postings p JOIN journal_entries e ON e.id = p.entry_id
                        WHERE e.source = ? AND p.account_id = ? ORDER BY p.id
                        """,
                        BigDecimal.class, source, account.getId())
                .stream()
                .map(BigDecimal::toPlainString)
                .toList();
    }

    private Map<String, Object> waiver(LedgerAccount account) {
        return jdbcTemplate.queryForMap(
                "SELECT fee_month, reason FROM monthly_fee_waivers WHERE account_id = ?", account.getId());
    }

    private void assertBalance(LedgerAccount account, String expected) {
        assertEquals(expected, jdbcTemplate.queryForObject(
                "SELECT balance FROM ledger_accounts WHERE id = ?", BigDecimal.class, account.getId())
                .toPlainString());
    }

    private static long newUserId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }
}
