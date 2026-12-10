package com.bank.management.fraud.rule;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * NEW_DESTINATION (DESIGN §9): no transfer from → to has ever COMPLETED, and the amount is at least
 * {@code minAmount}. Sending a large sum to someone new is a classic sign of a scam.
 *
 * <p>The amount is tested first: it costs nothing, and most transfers are small, so the database is
 * only asked when it matters.
 */
public record NewDestinationRule(String code, int weight, BigDecimal minAmount) implements FraudRule {

    static NewDestinationRule from(String code, int weight, RuleParameters parameters) {
        return new NewDestinationRule(code, weight, parameters.amount("minAmount"));
    }

    @Override
    public RuleType type() {
        return RuleType.NEW_DESTINATION;
    }

    @Override
    public boolean triggers(TransferCheck check, FraudHistory history, Instant now) {
        return check.amount().compareTo(minAmount) >= 0
                && !history.hasCompletedTransfer(check.fromAccountId(), check.toAccountId());
    }
}
