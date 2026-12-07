package com.bank.management.auth.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The one source of "now" for the whole service (DESIGN §5.6).
 *
 * <p>Why a bean instead of {@code Instant.now()}: code that reads the system clock directly can
 * only be tested by waiting. A lockout that ends after 15 minutes, a refresh token valid 7 days,
 * a reset link valid 30 minutes: with an injected Clock, a test pins the time and moves it
 * forward in one line. UTC, because every timestamp is stored in UTC (§17).
 */
@Configuration
public class ClockConfiguration {
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
