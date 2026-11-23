package com.bank.management.ledger.fraud;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("dev")
public class DevFraudClientConfiguration {
    @Bean
    FraudClient devFraudClient() {
        return new DevFraudClient();
    }
}
