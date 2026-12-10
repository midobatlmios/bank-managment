package com.bank.management.fraud.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The one source of "now" for the whole service (DESIGN §5.6). The rules depend on time ("5 checks
 * in 10 minutes", "between 00:00 and 05:00"), so tests pin the clock instead of waiting. UTC, like
 * every stored timestamp (§17); the night rule converts to Casablanca time itself.
 */
@Configuration(proxyBeanMethods = false)
public class ClockConfiguration {
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
