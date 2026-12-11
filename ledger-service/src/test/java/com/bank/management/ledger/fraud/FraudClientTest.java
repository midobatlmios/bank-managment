package com.bank.management.ledger.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;

/** Which fraud client each profile gets (task 5.7: the real one everywhere except in tests). */
class FraudClientTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withBean(RestClient.Builder.class, RestClient::builder)
            .withUserConfiguration(FraudClientConfiguration.class, TestFraudClientConfiguration.class)
            .withPropertyValues(
                    "banking.fraud-client.base-url=http://127.0.0.1:8083",
                    "banking.fraud-client.service-key=" + "k".repeat(32));

    private final FraudCheckRequest request = new FraudCheckRequest(
            "transfer-reference",
            15,
            101,
            202,
            new BigDecimal("125.50"));

    /** No more always-ALLOW stub in dev: a running ledger always asks fraud-service. */
    @Test
    void devAndProdUseTheHttpClient() {
        for (String profile : List.of("dev", "prod")) {
            contextRunner.withPropertyValues("spring.profiles.active=" + profile)
                    .run(context -> assertThat(context.getBean(FraudClient.class)).isInstanceOf(HttpFraudClient.class));
        }
    }

    @Test
    void testProfileSelectsConfigurableClient() {
        contextRunner.withPropertyValues("spring.profiles.active=test")
                .run(context -> {
                    // @Primary: the stub wins over the HTTP client built next to it.
                    assertThat(context.getBean(FraudClient.class)).isInstanceOf(TestFraudClient.class);
                    TestFraudClient client = context.getBean(TestFraudClient.class);
                    assertEquals(FraudDecision.ALLOW, client.check(request).decision());

                    FraudCheckResponse review = new FraudCheckResponse(
                            FraudDecision.REVIEW,
                            42,
                            List.of("HIGH_AMOUNT"));
                    client.setResponse(review);
                    assertEquals(review, client.check(request));

                    client.setDecision(FraudDecision.BLOCK);
                    assertEquals(FraudDecision.BLOCK, client.check(request).decision());

                    client.setUnavailable();
                    assertThrows(FraudUnavailableException.class, () -> client.check(request));
                    client.reset();
                    assertEquals(FraudDecision.ALLOW, client.check(request).decision());
                });
    }

    /** Better a ledger that refuses to start than one whose every check gets 401. */
    @Test
    void missingServiceKeyStopsTheStartup() {
        contextRunner.withPropertyValues("spring.profiles.active=dev", "banking.fraud-client.service-key=")
                .run(context -> assertThat(context).hasFailed());
    }
}
