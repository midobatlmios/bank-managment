package com.bank.management.ledger.transfer;

import com.bank.management.common.core.error.BusinessException;
import org.springframework.stereotype.Service;

/**
 * Runs a held transfer once its hold is lifted (DESIGN §8.5 "Held transfers"): steps 6 and 7 again.
 * Step 6 runs in one transaction; if the money can't move for a business reason (insufficient funds,
 * frozen, closed, daily limit), that transaction has rolled back, and a new one saves FAILED with the
 * reason. Any other error is not a business outcome: it goes up to the caller (event retry, next job run).
 *
 * <p>No {@code @Transactional} here on purpose, like {@link TransferService}: each step must be its own
 * transaction, so a failed step 6 can't take the FAILED row down with it.
 */
@Service
public class HeldTransfers {
    private final TransferTransactionService transactions;

    public HeldTransfers(TransferTransactionService transactions) {
        this.transactions = transactions;
    }

    /** Task 5.8: fraud-service resolved the alert as FALSE_POSITIVE. */
    public void runAfterFalsePositive(String reference, long alertId, long alertAccountId) {
        try {
            transactions.runReleasedHold(reference, alertId, alertAccountId);
        } catch (BusinessException failure) {
            requireBusinessFailure(failure);
            transactions.failReleasedHold(reference, alertId, alertAccountId, failure);
        }
    }

    /** Task 5.9: fraud-service answered the recheck of a hold made while it was down. */
    public RecheckOutcome applyRecheck(long transferId, FraudOutcome fraud) {
        try {
            return transactions.applyRecheck(transferId, fraud);
        } catch (BusinessException failure) {
            requireBusinessFailure(failure);
            return transactions.failRecheckedHold(transferId, fraud, failure);
        }
    }

    private static void requireBusinessFailure(BusinessException failure) {
        if (!TransferService.BUSINESS_FAILURES.contains(failure.getErrorCode())) {
            throw failure;
        }
    }
}
