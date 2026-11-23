package com.bank.management.ledger.fraud;

import java.util.List;
import java.util.Objects;

public record FraudCheckResponse(
        FraudDecision decision,
        int score,
        List<String> triggeredRules) {
    public FraudCheckResponse {
        Objects.requireNonNull(decision, "decision");
        triggeredRules = List.copyOf(triggeredRules);
    }
}
