package com.bank.management.ledger.transfer;

import java.util.Objects;

/** What we write in {@code fraud_decision} and {@code fraud_score}. The score is null when UNCHECKED. */
public record FraudOutcome(TransferFraudDecision decision, Integer score) {
    public FraudOutcome {
        Objects.requireNonNull(decision, "decision");
    }

    public static FraudOutcome unchecked() {
        return new FraudOutcome(TransferFraudDecision.UNCHECKED, null);
    }
}
