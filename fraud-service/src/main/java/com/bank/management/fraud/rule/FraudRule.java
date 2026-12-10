package com.bank.management.fraud.rule;

import java.time.Instant;

/**
 * One fraud rule, ready to run (DESIGN §9). Built from a {@code fraud_rules} row by
 * {@link FraudRules#create}.
 *
 * <p><b>Why sealed:</b> the compiler knows the complete list of rule classes. A {@code switch} over
 * them must handle every one, so adding a sixth type without updating the code that builds or shows
 * rules is a compile error, not a surprise in production.
 *
 * <p><b>Why records:</b> a rule is only its settings. It holds no state between checks, so one
 * instance can be shared by every request at the same time.
 */
public sealed interface FraudRule
        permits HighAmountRule, VelocityRule, NewDestinationRule, NightActivityRule, RepeatedFailuresRule {

    /** Unique name, for example {@code HIGH_AMOUNT}; listed in an alert's {@code triggered_rules}. */
    String code();

    /** Points added to the score when the rule fires, 1–100. */
    int weight();

    RuleType type();

    /**
     * Does this transfer look risky by this rule?
     *
     * @param now the moment of the check, from the service's {@code Clock}: never read the time
     *            inside a rule, or tests could not pin it
     */
    boolean triggers(TransferCheck check, FraudHistory history, Instant now);
}
