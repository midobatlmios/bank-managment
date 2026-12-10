package com.bank.management.fraud.rule;

import java.math.BigDecimal;
import java.time.Instant;

/** HIGH_AMOUNT (DESIGN §9): the amount is at least {@code minAmount}. Uses the request only. */
public record HighAmountRule(String code, int weight, BigDecimal minAmount) implements FraudRule {

    static HighAmountRule from(String code, int weight, RuleParameters parameters) {
        return new HighAmountRule(code, weight, parameters.amount("minAmount"));
    }

    @Override
    public RuleType type() {
        return RuleType.HIGH_AMOUNT;
    }

    @Override
    public boolean triggers(TransferCheck check, FraudHistory history, Instant now) {
        // compareTo, never equals: 20000.0 and 20000.00 are equal amounts but not equal BigDecimals.
        return check.amount().compareTo(minAmount) >= 0;
    }
}
