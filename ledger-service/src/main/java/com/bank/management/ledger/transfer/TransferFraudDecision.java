package com.bank.management.ledger.transfer;

/**
 * {@code transfers.fraud_decision} (DESIGN §8.1). Not the same as the fraud service's own
 * {@code FraudDecision}: UNCHECKED is ours. It means "the fraud service was down and the
 * amount was small enough to go ahead anyway" (§8.5 step 5).
 */
public enum TransferFraudDecision {
    ALLOW,
    REVIEW,
    BLOCK,
    UNCHECKED
}
