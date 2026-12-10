package com.bank.management.fraud.rule;

import java.time.Duration;
import java.time.Instant;

/**
 * VELOCITY (DESIGN §9): more than {@code maxChecks} pre-checks from the same account in the last
 * {@code windowMinutes}.
 *
 * <p>The current check is not in {@code check_requests} yet (task 5.3 saves it with the answer), so
 * with {@code maxChecks = 5} the rule fires when 5 earlier checks are found: this one is the 6th,
 * "more than 5".
 *
 * <p>It counts <i>checks</i>, not completed transfers, on purpose: someone trying many transfers that
 * get refused is exactly what this rule wants to see.
 */
public record VelocityRule(String code, int weight, int maxChecks, Duration window) implements FraudRule {

    static VelocityRule from(String code, int weight, RuleParameters parameters) {
        return new VelocityRule(
                code,
                weight,
                parameters.integer("maxChecks", 1, 1_000),
                Duration.ofMinutes(parameters.integer("windowMinutes", 1, 24 * 60)));
    }

    @Override
    public RuleType type() {
        return RuleType.VELOCITY;
    }

    @Override
    public boolean triggers(TransferCheck check, FraudHistory history, Instant now) {
        return history.countChecksSince(check.fromAccountId(), now.minus(window)) >= maxChecks;
    }
}
