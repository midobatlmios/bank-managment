package com.bank.management.ledger.jobs;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.interest.InterestCalculator;
import com.bank.management.ledger.journal.JournalEntryDraft;
import com.bank.management.ledger.journal.PostingDirection;
import com.bank.management.ledger.journal.PostingLine;
import com.bank.management.ledger.journal.PostingService;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * DESIGN §8.6: on the 1st, pay interest for the month that just ended:
 * Σ(positive daily closing balance × rate / 100 / 365), rounded once, HALF_EVEN, to 2 decimals
 * ({@link InterestCalculator}, task 2.2). Posted only if it is more than 0.
 *
 * <p>The daily closing balances come from {@code daily_balances} (task 2.10). The job first
 * runs the snapshot job itself: it is idempotent, so this costs nothing when last night's run
 * worked, and fills the gap when it didn't. Interest never depends on job timing.
 *
 * <p>Idempotent like the fee job: accounts with a MONTHLY_INTEREST entry for the month are
 * skipped, and the unique {@code (source, source_ref)} refuses a double posting.
 */
@Component
public class MonthlyInterestJob {
    static final String SOURCE = "MONTHLY_INTEREST";
    private static final Logger log = LoggerFactory.getLogger(MonthlyInterestJob.class);

    private final JdbcTemplate jdbcTemplate;
    private final PostingService postingService;
    private final LedgerAccountRepository accountRepository;
    private final DailyBalanceSnapshotJob snapshotJob;
    private final Clock clock;
    private final ZoneId businessZone;

    public MonthlyInterestJob(
            JdbcTemplate jdbcTemplate,
            PostingService postingService,
            LedgerAccountRepository accountRepository,
            DailyBalanceSnapshotJob snapshotJob,
            Clock clock,
            @Value("${banking.business-time-zone}") String businessZone) {
        this.jdbcTemplate = jdbcTemplate;
        this.postingService = postingService;
        this.accountRepository = accountRepository;
        this.snapshotJob = snapshotJob;
        this.clock = clock;
        this.businessZone = ZoneId.of(businessZone);
    }

    private record Due(long accountId, BigDecimal annualRatePercent, LocalDate openingDay) {
    }

    /** The scheduled run: the month that just ended. */
    public int run() {
        return run(BankMonth.justEnded(clock, businessZone));
    }

    /** @return how many accounts were paid interest */
    int run(BankMonth month) {
        if (!month.hasEnded(clock)) {
            throw new IllegalArgumentException("Interest for " + month.month() + " can only be paid once it has ended");
        }
        snapshotJob.run();
        long interestExpenseId = accountRepository.findBySystemCode("INTEREST_EXPENSE_MAD")
                .orElseThrow(() -> new IllegalStateException("INTEREST_EXPENSE_MAD system account is missing"))
                .getId();
        int paid = 0;
        for (Due due : accountsDue(month)) {
            List<BigDecimal> balances = closingBalances(due.accountId(), month);
            LocalDate from = due.openingDay().isAfter(month.firstDay()) ? due.openingDay() : month.firstDay();
            long expectedDays = ChronoUnit.DAYS.between(from, month.lastDay()) + 1;
            if (balances.size() != expectedDays) {
                // Should never happen (the snapshot job just ran). Paying on missing days would
                // underpay the customer, so skip the account and say so loudly.
                log.error("Interest for {} not paid on account {}: {} daily balances, expected {}",
                        month.month(), due.accountId(), balances.size(), expectedDays);
                continue;
            }
            BigDecimal interest = InterestCalculator.monthlyInterest(balances, due.annualRatePercent());
            if (interest.signum() <= 0) {
                continue;
            }
            try {
                postingService.post(new JournalEntryDraft(
                        "INTEREST",
                        SOURCE,
                        month.sourceRef(due.accountId()),
                        "MAD",
                        "Interest " + month.month(),
                        List.of(
                                new PostingLine(interestExpenseId, PostingDirection.DEBIT, interest),
                                new PostingLine(due.accountId(), PostingDirection.CREDIT, interest))));
                paid++;
            } catch (BusinessException refused) {
                // DUPLICATE: another run paid it meanwhile. ACCOUNT_CLOSED: closed meanwhile.
                if (refused.getErrorCode() != ErrorCode.DUPLICATE
                        && refused.getErrorCode() != ErrorCode.ACCOUNT_CLOSED) {
                    throw refused;
                }
            }
        }
        return paid;
    }

    /** ACTIVE customer accounts, open at the end of the month, with a rate, not yet paid. */
    private List<Due> accountsDue(BankMonth month) {
        return jdbcTemplate.query(
                """
                SELECT a.id, p.annual_interest_rate, a.opened_at
                FROM ledger_accounts a
                JOIN account_products p ON p.id = a.product_id
                WHERE a.kind = 'CUSTOMER' AND a.status = 'ACTIVE'
                  AND p.annual_interest_rate > 0
                  AND a.opened_at < ?
                  AND NOT EXISTS (SELECT 1 FROM journal_entries e
                                  WHERE e.source = 'MONTHLY_INTEREST' AND e.source_ref = CONCAT(a.id, ':', ?))
                ORDER BY a.id
                """,
                (row, rowNumber) -> new Due(
                        row.getLong("id"),
                        row.getBigDecimal("annual_interest_rate"),
                        row.getTimestamp("opened_at").toInstant().atZone(businessZone).toLocalDate()),
                Timestamp.from(month.end()), month.month().toString());
    }

    private List<BigDecimal> closingBalances(long accountId, BankMonth month) {
        return jdbcTemplate.queryForList(
                """
                SELECT closing_balance FROM daily_balances
                WHERE account_id = ? AND balance_date BETWEEN ? AND ?
                ORDER BY balance_date
                """,
                BigDecimal.class, accountId, Date.valueOf(month.firstDay()), Date.valueOf(month.lastDay()));
    }
}
