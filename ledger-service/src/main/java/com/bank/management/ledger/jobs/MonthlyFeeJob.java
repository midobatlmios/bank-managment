package com.bank.management.ledger.jobs;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.journal.JournalEntryDraft;
import com.bank.management.ledger.journal.PostingDirection;
import com.bank.management.ledger.journal.PostingLine;
import com.bank.management.ledger.journal.PostingService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * DESIGN §8.6: on the 1st, charge each account the monthly fee of its product for the month
 * that just ended. If PostingService refuses the debit (not enough money within the overdraft
 * limit, or a freeze), the fee is <b>waived</b> instead: logged, and stored as a waiver.
 *
 * <p><b>Idempotent, two ways.</b> The job only picks accounts that have neither a FEE entry nor
 * a waiver for that month, so a second run does nothing. And if two runs ever overlapped, the
 * unique {@code (source, source_ref)} of journal entries refuses the second posting (DUPLICATE).
 *
 * <p>Each account is its own transaction (PostingService.post starts one): one account's
 * problem can't undo the fees already charged to the others.
 */
@Component
public class MonthlyFeeJob {
    static final String SOURCE = "MONTHLY_FEE";
    private static final Logger log = LoggerFactory.getLogger(MonthlyFeeJob.class);
    /** What PostingService says when the account can't pay: the fee is waived (§8.6). */
    private static final Set<ErrorCode> WAIVE_ON = Set.of(ErrorCode.INSUFFICIENT_FUNDS, ErrorCode.ACCOUNT_FROZEN);

    private final JdbcTemplate jdbcTemplate;
    private final PostingService postingService;
    private final LedgerAccountRepository accountRepository;
    private final Clock clock;
    private final ZoneId businessZone;

    public MonthlyFeeJob(
            JdbcTemplate jdbcTemplate,
            PostingService postingService,
            LedgerAccountRepository accountRepository,
            Clock clock,
            @Value("${banking.business-time-zone}") String businessZone) {
        this.jdbcTemplate = jdbcTemplate;
        this.postingService = postingService;
        this.accountRepository = accountRepository;
        this.clock = clock;
        this.businessZone = ZoneId.of(businessZone);
    }

    public record Result(int charged, int waived) {
    }

    private record Due(long accountId, BigDecimal fee) {
    }

    /** The scheduled run: the month that just ended. */
    public Result run() {
        return run(BankMonth.justEnded(clock, businessZone));
    }

    Result run(BankMonth month) {
        if (!month.hasEnded(clock)) {
            throw new IllegalArgumentException("The fee for " + month.month() + " can only be charged once it has ended");
        }
        long feeIncomeId = systemAccountId("FEE_INCOME_MAD");
        int charged = 0;
        int waived = 0;
        for (Due due : accountsDue(month)) {
            try {
                postingService.post(new JournalEntryDraft(
                        "FEE",
                        SOURCE,
                        month.sourceRef(due.accountId()),
                        "MAD",
                        "Monthly fee " + month.month(),
                        List.of(
                                new PostingLine(due.accountId(), PostingDirection.DEBIT, due.fee()),
                                new PostingLine(feeIncomeId, PostingDirection.CREDIT, due.fee()))));
                charged++;
            } catch (BusinessException refused) {
                if (WAIVE_ON.contains(refused.getErrorCode())) {
                    waive(due, month, refused.getErrorCode());
                    waived++;
                } else if (refused.getErrorCode() != ErrorCode.DUPLICATE
                        && refused.getErrorCode() != ErrorCode.ACCOUNT_CLOSED) {
                    // DUPLICATE: another run charged it meanwhile. ACCOUNT_CLOSED: closed meanwhile.
                    // Anything else is unexpected: stop loudly.
                    throw refused;
                }
            }
        }
        return new Result(charged, waived);
    }

    /** ACTIVE customer accounts, open at the end of the month, with a fee, not yet decided. */
    private List<Due> accountsDue(BankMonth month) {
        return jdbcTemplate.query(
                """
                SELECT a.id, p.monthly_fee
                FROM ledger_accounts a
                JOIN account_products p ON p.id = a.product_id
                WHERE a.kind = 'CUSTOMER' AND a.status = 'ACTIVE'
                  AND p.monthly_fee > 0
                  AND a.opened_at < ?
                  AND NOT EXISTS (SELECT 1 FROM journal_entries e
                                  WHERE e.source = 'MONTHLY_FEE' AND e.source_ref = CONCAT(a.id, ':', ?))
                  AND NOT EXISTS (SELECT 1 FROM monthly_fee_waivers w
                                  WHERE w.account_id = a.id AND w.fee_month = ?)
                ORDER BY a.id
                """,
                (row, rowNumber) -> new Due(row.getLong("id"), row.getBigDecimal("monthly_fee")),
                Timestamp.from(month.end()), month.month().toString(), month.month().toString());
    }

    /** The waiver is a database row, not just a log line: it makes the decision final. */
    private void waive(Due due, BankMonth month, ErrorCode reason) {
        jdbcTemplate.update(
                """
                INSERT INTO monthly_fee_waivers (account_id, fee_month, reason, created_at) VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE reason = reason
                """,
                due.accountId(), month.month().toString(), reason.name(), Timestamp.from(Instant.now(clock)));
        log.info("Monthly fee {} for {} waived on account {}: {}", due.fee(), month.month(), due.accountId(), reason);
    }

    private long systemAccountId(String code) {
        return accountRepository.findBySystemCode(code)
                .orElseThrow(() -> new IllegalStateException(code + " system account is missing"))
                .getId();
    }
}
