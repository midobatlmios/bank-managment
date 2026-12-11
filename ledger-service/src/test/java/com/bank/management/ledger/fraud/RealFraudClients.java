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
        return pointingAt(baseUrl, Duration.ofMillis(800));
    }

    /**
     * Same client, another time to answer. For tests about what an answer <i>does</i>, not about the
     * 800 ms limit (HttpFraudClientTest covers that): on a busy machine a fresh WireMock can take longer
     * than 800 ms to answer, and the test would then see "unavailable" instead of the answer it set up.
     */
    public static FraudClient pointingAt(String baseUrl, Duration readTimeout) {
        return FraudClientConfiguration.create(
                RestClient.builder(),
                new FraudClientProperties(baseUrl, SERVICE_KEY, Duration.ofMillis(200), readTimeout),
                FraudClientConfiguration.newCircuitBreaker());
    }
}
