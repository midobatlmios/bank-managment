package com.bank.management.notification.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The one source of "now" for the whole service, as in the other services: a test can pin the
 * time instead of waiting (the 90-day cleanup, task 4.13). UTC, like every stored timestamp (§17).
 */
@Configuration(proxyBeanMethods = false)
public class ClockConfiguration {
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
