package com.bank.management.fraud.rule;

import java.time.Duration;
import java.time.Instant;

/**
 * REPEATED_FAILURES (DESIGN §9): at least {@code minFailures} transfers from this account FAILED or
 * were REJECTED in the last {@code windowMinutes}. Someone guessing limits, or testing a stolen
 * account, fails a lot before it works.
 */
public record RepeatedFailuresRule(String code, int weight, int minFailures, Duration window) implements FraudRule {

    static RepeatedFailuresRule from(String code, int weight, RuleParameters parameters) {
        return new RepeatedFailuresRule(
                code,
                weight,
                parameters.integer("minFailures", 1, 1_000),
                Duration.ofMinutes(parameters.integer("windowMinutes", 1, 24 * 60)));
    }

    @Override
    public RuleType type() {
        return RuleType.REPEATED_FAILURES;
    }

    @Override
    public boolean triggers(TransferCheck check, FraudHistory history, Instant now) {
        return history.countFailuresSince(check.fromAccountId(), now.minus(window)) >= minFailures;
    }
}
