package com.bank.management.ledger.fraud;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

/**
 * The fraud client every Spring test gets. {@code @Primary}, so it wins over the real HTTP client,
 * which is also built in tests (task 5.7). Only in the test code, so a running ledger can never
 * "allow" everything by mistake.
 */
@Configuration(proxyBeanMethods = false)
@Profile("test")
class TestFraudClientConfiguration {
    @Bean
    @Primary
    TestFraudClient testFraudClient() {
        return new TestFraudClient();
    }
}
