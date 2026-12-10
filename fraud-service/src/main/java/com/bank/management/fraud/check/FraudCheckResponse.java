package com.bank.management.fraud.check;

import com.bank.management.fraud.rule.RiskAssessment.Decision;
import java.util.List;

/**
 * The answer to the ledger: the same three fields its {@code FraudCheckResponse} reads. No alert id:
 * the ledger learns about alerts from events ({@code fraud.alert.*}), and finds the held transfer by
 * its reference.
 */
public record FraudCheckResponse(Decision decision, int score, List<String> triggeredRules) {
    public FraudCheckResponse {
        triggeredRules = List.copyOf(triggeredRules);
    }
}
