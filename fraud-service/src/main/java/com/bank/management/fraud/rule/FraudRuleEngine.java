package com.bank.management.fraud.rule;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Runs every enabled rule on a transfer and adds up the score (DESIGN §9). The pre-check endpoint
 * (task 5.3) calls {@link #assess}; it saves the answer and creates the alert.
 *
 * <p>"Now" is read <b>once</b> per check, from the {@link Clock}, and given to every rule: all rules
 * judge the same moment, and a test pins it.
 */
public class FraudRuleEngine {
    private final FraudRuleCache cache;
    private final FraudHistory history;
    private final Clock clock;

    public FraudRuleEngine(FraudRuleCache cache, FraudHistory history, Clock clock) {
        this.cache = cache;
        this.history = history;
        this.clock = clock;
    }

    public RiskAssessment assess(TransferCheck check) {
        return assess(check, clock.instant());
    }

    /**
     * Same, at a moment the caller already read: the pre-check stamps its row and its alert with the
     * same instant the rules judged.
     */
    public RiskAssessment assess(TransferCheck check, Instant now) {
        List<FraudRule> triggered = cache.rules().stream()
                .filter(rule -> rule.triggers(check, history, now))
                .toList();
        return RiskAssessment.of(triggered);
    }
}
