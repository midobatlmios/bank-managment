package com.bank.management.ledger.fraud;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

public final class TestFraudClient implements FraudClient {
    private final AtomicReference<Outcome> outcome = new AtomicReference<>(Outcome.allow());
    private final AtomicReference<FraudClient> forwardTo = new AtomicReference<>();
    private final List<FraudCheckRequest> requests = new CopyOnWriteArrayList<>();

    @Override
    public FraudCheckResponse check(FraudCheckRequest request) {
        requests.add(request);
        FraudClient real = forwardTo.get();
        if (real != null) {
            return real.check(request);
        }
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

    /**
     * Sends every check to {@code real} until {@link #reset()}: a test then runs real transfers
     * through the real HTTP client, against a fake fraud-service (task 5.7).
     */
    public void forwardTo(FraudClient real) {
        forwardTo.set(Objects.requireNonNull(real, "real"));
    }

    /** Every check asked since the last {@link #reset()} or {@link #clearRequests()}, in order. */
    public List<FraudCheckRequest> requests() {
        return List.copyOf(requests);
    }

    public void clearRequests() {
        requests.clear();
    }

    public void reset() {
        forwardTo.set(null);
        outcome.set(Outcome.allow());
        requests.clear();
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
