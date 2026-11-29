package com.bank.management.ledger.transfer;

/** {@code transfers.hold_reason} (DESIGN §8.1): why a transfer is ON_HOLD. */
public enum HoldReason {
    /** The fraud service answered REVIEW: a person must look at it. */
    FRAUD_REVIEW,
    /** The fraud service was down and the amount was ≥ 2,000. A job retries the check later. */
    FRAUD_UNAVAILABLE
}
