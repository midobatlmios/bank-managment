package com.bank.management.ledger.reconciliation;

import com.bank.management.ledger.reconciliation.ReconciliationReport.BalanceMismatch;
import com.bank.management.ledger.reconciliation.ReconciliationReport.TrialBalanceLine;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The three checks of DESIGN §8.7. They only read: reconciliation never fixes anything.
 *
 * <p><b>Why REPEATABLE READ here</b>, when the money transactions use READ COMMITTED (§5.2):
 * the three queries must describe the same moment. Under REPEATABLE READ the first read freezes
 * a snapshot, and every later read in this transaction sees that same snapshot. So a transfer
 * that commits halfway through can't make check 2 see its postings but not its new balance.
 * A posting and its balance update are always committed together, so inside one snapshot they
 * always agree, unless something is really wrong. The transaction only reads, so the frozen
 * view can't cause a wrong write (the trap from the task 2.6 experiment).
 */
@Component
public class ReconciliationChecks {
    private final JdbcTemplate jdbcTemplate;

    public ReconciliationChecks(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReconciliationReport check() {
        List<Long> unbalanced = unbalancedEntries();
        List<BalanceMismatch> mismatches = balanceMismatches();
        return new ReconciliationReport(
                unbalanced.size(),
                unbalanced.stream().limit(ReconciliationReport.MAX_LISTED).toList(),
                mismatches.size(),
                mismatches.stream().limit(ReconciliationReport.MAX_LISTED).toList(),
                trialBalance());
    }

    /** Check 1: every journal entry has debits = credits. */
    private List<Long> unbalancedEntries() {
        return jdbcTemplate.queryForList(
                """
                SELECT entry_id FROM postings
                GROUP BY entry_id
                HAVING SUM(CASE WHEN direction = 'DEBIT' THEN amount ELSE 0 END)
                    <> SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE 0 END)
                ORDER BY entry_id
                """,
                Long.class);
    }

    /**
     * Check 2: for every customer account, the cached balance = credits − debits of its
     * postings, and the last posting's {@code balance_after} = the cached balance. An account
     * with no postings must have a balance of 0. System accounts have no cached balance (§4).
     */
    private List<BalanceMismatch> balanceMismatches() {
        return jdbcTemplate.query(
                """
                SELECT a.id, a.balance, COALESCE(s.from_postings, 0) AS from_postings, last.balance_after
                FROM ledger_accounts a
                LEFT JOIN (
                    SELECT account_id,
                           SUM(CASE direction WHEN 'CREDIT' THEN amount ELSE -amount END) AS from_postings,
                           MAX(id) AS last_id
                    FROM postings
                    GROUP BY account_id
                ) s ON s.account_id = a.id
                LEFT JOIN postings last ON last.id = s.last_id
                WHERE a.kind = 'CUSTOMER'
                  AND (a.balance <> COALESCE(s.from_postings, 0)
                       OR (s.last_id IS NOT NULL
                           AND (last.balance_after IS NULL OR last.balance_after <> a.balance)))
                ORDER BY a.id
                """,
                (row, rowNumber) -> new BalanceMismatch(
                        row.getLong("id"),
                        row.getBigDecimal("balance").toPlainString(),
                        row.getBigDecimal("from_postings").toPlainString(),
                        plain(row.getBigDecimal("balance_after"))));
    }

    /**
     * Check 3, per currency: the balances of the debit-normal accounts (ASSET, EXPENSE:
     * debits − credits) add up to those of the credit-normal accounts (LIABILITY, EQUITY,
     * INCOME: credits − debits). This is the accountant's "the books balance".
     */
    private List<TrialBalanceLine> trialBalance() {
        return jdbcTemplate.query(
                """
                SELECT a.currency,
                       COALESCE(SUM(CASE WHEN a.type IN ('ASSET', 'EXPENSE')
                           THEN CASE p.direction WHEN 'DEBIT' THEN p.amount ELSE -p.amount END
                           ELSE 0 END), 0) AS debit_normal,
                       COALESCE(SUM(CASE WHEN a.type IN ('LIABILITY', 'EQUITY', 'INCOME')
                           THEN CASE p.direction WHEN 'CREDIT' THEN p.amount ELSE -p.amount END
                           ELSE 0 END), 0) AS credit_normal
                FROM postings p
                JOIN ledger_accounts a ON a.id = p.account_id
                GROUP BY a.currency
                ORDER BY a.currency
                """,
                (row, rowNumber) -> {
                    BigDecimal debitNormal = row.getBigDecimal("debit_normal");
                    BigDecimal creditNormal = row.getBigDecimal("credit_normal");
                    return new TrialBalanceLine(
                            row.getString("currency"),
                            debitNormal.toPlainString(),
                            creditNormal.toPlainString(),
                            debitNormal.compareTo(creditNormal) == 0);
                });
    }

    private static String plain(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }
}
