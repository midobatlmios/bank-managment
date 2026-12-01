package com.bank.management.ledger.reconciliation;

import java.util.List;

/**
 * What the three checks of DESIGN §8.7 found. Stored as the run's {@code details} JSON.
 *
 * <p>Amounts are strings on purpose: MySQL's JSON column rewrites numbers (300.00 becomes
 * 300.0, see migration V5), and a report about exact money should show exact money.
 *
 * <p>Lists are cut at {@link #MAX_LISTED} items so that one huge problem can't make a huge
 * row; the counts are always complete.
 */
public record ReconciliationReport(
        int unbalancedEntryCount,
        List<Long> unbalancedEntryIds,
        int balanceMismatchCount,
        List<BalanceMismatch> balanceMismatches,
        List<TrialBalanceLine> trialBalance) {

    public static final int MAX_LISTED = 100;

    public ReconciliationReport {
        unbalancedEntryIds = List.copyOf(unbalancedEntryIds);
        balanceMismatches = List.copyOf(balanceMismatches);
        trialBalance = List.copyOf(trialBalance);
    }

    /** Check 2: a customer account whose cached balance disagrees with its postings. */
    public record BalanceMismatch(
            long accountId,
            String cachedBalance,
            String balanceFromPostings,
            String lastBalanceAfter) {
    }

    /** Check 3, one line per currency: debit-normal total vs credit-normal total. */
    public record TrialBalanceLine(
            String currency,
            String debitNormalTotal,
            String creditNormalTotal,
            boolean balanced) {
    }

    /** Problems found: unbalanced entries + wrong balances + currencies whose books don't balance. */
    public int mismatchCount() {
        int unbalancedCurrencies = (int) trialBalance.stream().filter(line -> !line.balanced()).count();
        return unbalancedEntryCount + balanceMismatchCount + unbalancedCurrencies;
    }

    public boolean ok() {
        return mismatchCount() == 0;
    }
}
