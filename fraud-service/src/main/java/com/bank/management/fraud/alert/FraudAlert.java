package com.bank.management.fraud.alert;

import com.bank.management.fraud.rule.RiskAssessment.Decision;
import com.bank.management.fraud.rule.RiskAssessment.Severity;
import java.time.Instant;
import java.util.List;

/** One {@code fraud_alerts} row, as read. Changes go through {@link AlertRepository}'s update methods. */
public record FraudAlert(
        long id,
        String reference,
        long userId,
        long accountId,
        String transferReference,
        List<String> triggeredRules,
        int riskScore,
        Severity severity,
        Decision decision,
        AlertStatus status,
        CustomerResponse customerResponse,
        Long assignedTo,
        String resolutionNotes,
        Instant resolvedAt,
        Long resolvedBy,
        long version,
        Instant createdAt,
        Instant updatedAt) {

    public FraudAlert {
        triggeredRules = List.copyOf(triggeredRules);
    }
}
