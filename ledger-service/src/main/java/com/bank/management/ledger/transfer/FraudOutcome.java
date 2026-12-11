package com.bank.management.ledger.transfer;

import com.bank.management.ledger.fraud.FraudCheckResponse;
import java.util.Objects;

/** What we write in {@code fraud_decision} and {@code fraud_score}. The score is null when UNCHECKED. */
public record FraudOutcome(TransferFraudDecision decision, Integer score) {
    public FraudOutcome {
        Objects.requireNonNull(decision, "decision");
    }

    public static FraudOutcome unchecked() {
        return new FraudOutcome(TransferFraudDecision.UNCHECKED, null);
    }

    /** A real answer from fraud-service (step 5, and the recheck job of task 5.9). */
    public static FraudOutcome of(FraudCheckResponse answer) {
        return new FraudOutcome(TransferFraudDecision.valueOf(answer.decision().name()), answer.score());
    }
}
