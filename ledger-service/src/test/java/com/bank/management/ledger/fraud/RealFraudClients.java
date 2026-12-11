package com.bank.management.ledger.fraud;

import java.time.Duration;
import org.springframework.web.client.RestClient;

/**
 * Builds the real HTTP fraud client for tests in other packages (the factory in
 * {@link FraudClientConfiguration} stays package-private): same timeouts as {@code application.yml},
 * a fresh circuit breaker each time.
 */
public final class RealFraudClients {
    public static final String SERVICE_KEY = "k".repeat(32);

    private RealFraudClients() {
    }

    /** 800 ms to answer, 200 ms to connect, as in {@code application.yml}. */
    public static FraudClient pointingAt(String baseUrl) {
        return FraudClientConfiguration.create(
                RestClient.builder(),
                new FraudClientProperties(baseUrl, SERVICE_KEY, Duration.ofMillis(200), Duration.ofMillis(800)),
                FraudClientConfiguration.newCircuitBreaker());
    }
}
