package com.bank.management.ledger.fraud;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

public final class TestFraudClient implements FraudClient {
    private final AtomicReference<Outcome> outcome = new AtomicReference<>(Outcome.allow());

    @Override
    public FraudCheckResponse check(FraudCheckRequest request) {
        Outcome current = outcome.get();
        if (current.unavailable()) {
            throw new FraudUnavailableException("Fraud check is unavailable in this test");
        }
        return current.response();
    }

    public void setResponse(FraudCheckResponse response) {
        outcome.set(Outcome.response(Objects.requireNonNull(response, "response")));
    }

    public void setDecision(FraudDecision decision) {
        setResponse(new FraudCheckResponse(decision, 0, List.of()));
    }

    public void setUnavailable() {
        outcome.set(Outcome.unavailableOutcome());
    }

    public void reset() {
        outcome.set(Outcome.allow());
    }

    private record Outcome(FraudCheckResponse response, boolean unavailable) {
        private static Outcome allow() {
            return response(new FraudCheckResponse(FraudDecision.ALLOW, 0, List.of()));
        }

        private static Outcome response(FraudCheckResponse response) {
            return new Outcome(response, false);
        }

        private static Outcome unavailableOutcome() {
            return new Outcome(null, true);
        }
    }
}
