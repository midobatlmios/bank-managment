package com.bank.management.ledger.demo;

import com.bank.management.common.web.security.ServiceCallInterceptor;
import com.bank.management.ledger.directory.AuthClientProperties;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Asks auth-service for the demo customers ({@code GET /internal/demo/customers}, profile {@code demo} on
 * both sides). Same base URL and service key as the user directory client.
 *
 * <p><b>Waits for auth.</b> Both services usually start together, and auth answers 503 until its own
 * seeding is done. So: ask every 5 seconds, up to {@code banking.demo.wait-for-auth} (3 minutes). After
 * that, the demo start fails loudly: a "demo" ledger without its customers is no use to the load tests.
 */
@Component
@Profile("demo")
class HttpDemoCustomerSource implements DemoCustomerSource {
    private static final Logger LOGGER = LoggerFactory.getLogger(HttpDemoCustomerSource.class);
    private static final Duration PAUSE = Duration.ofSeconds(5);

    private final RestClient restClient;
    private final Duration waitForAuth;

    HttpDemoCustomerSource(
            RestClient.Builder builder,
            AuthClientProperties properties,
            @Value("${banking.demo.wait-for-auth:3m}") Duration waitForAuth) {
        this.restClient = builder
                .baseUrl(properties.baseUrl())
                .requestInterceptor(new ServiceCallInterceptor("ledger-service", properties.serviceKey()))
                .build();
        this.waitForAuth = waitForAuth;
    }

    @Override
    public DemoCustomers fetch() {
        long deadline = System.nanoTime() + waitForAuth.toNanos();
        while (true) {
            try {
                return restClient.get().uri("/internal/demo/customers").retrieve().body(DemoCustomers.class);
            } catch (RestClientException notYet) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("auth-service gave no demo customers within " + waitForAuth
                            + ": is it running with the demo profile?", notYet);
                }
                LOGGER.info("Waiting for auth-service's demo customers: {}", notYet.getMessage());
                sleep();
            }
        }
    }

    private static void sleep() {
        try {
            Thread.sleep(PAUSE.toMillis());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for auth-service", exception);
        }
    }
}
