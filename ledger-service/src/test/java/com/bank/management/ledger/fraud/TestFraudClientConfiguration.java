package com.bank.management.ledger.fraud;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("test")
class TestFraudClientConfiguration {
    @Bean
    TestFraudClient testFraudClient() {
        return new TestFraudClient();
    }
}
