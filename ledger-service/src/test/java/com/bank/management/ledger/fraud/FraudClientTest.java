package com.bank.management.ledger.fraud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class FraudClientTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(
                    DevFraudClientConfiguration.class,
                    TestFraudClientConfiguration.class);

    private final FraudCheckRequest request = new FraudCheckRequest(
            "transfer-reference",
            15,
            101,
            202,
            new BigDecimal("125.50"));

    @Test
    void devProfileSelectsAlwaysAllowClient() {
        contextRunner.withPropertyValues("spring.profiles.active=dev")
                .run(context -> {
                    FraudClient client = context.getBean(FraudClient.class);
                    assertEquals(
                            new FraudCheckResponse(FraudDecision.ALLOW, 0, List.of()),
                            client.check(request));
                });
    }

    @Test
    void testProfileSelectsConfigurableClient() {
        contextRunner.withPropertyValues("spring.profiles.active=test")
                .run(context -> {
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

    @Test
    void noFraudStubIsProvidedOutsideDevAndTestProfiles() {
        contextRunner.withPropertyValues("spring.profiles.active=prod")
                .run(context -> {
                    org.assertj.core.api.Assertions.assertThat(context)
                            .doesNotHaveBean(FraudClient.class);
                });
    }
}
