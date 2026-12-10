package com.bank.management.fraud.rule;

/**
 * The kinds of rule fraud-service knows how to evaluate: one {@link FraudRule} class each. Same values
 * as the {@code chk_fraud_rules_type} constraint in V1.
 */
public enum RuleType {
    HIGH_AMOUNT,
    VELOCITY,
    NEW_DESTINATION,
    NIGHT_ACTIVITY,
    REPEATED_FAILURES
}
