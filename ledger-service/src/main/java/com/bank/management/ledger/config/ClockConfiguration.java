package com.bank.management.ledger.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The one source of "now" for the whole service (DESIGN §5.6).
 *
 * <p>Why a bean instead of {@code Instant.now()}: code that reads the system clock directly can
 * only be tested by waiting. A hold that expires after 48 h, a cash approval that expires after
 * 24 h, "idempotency records older than 7 days": with an injected Clock, a test pins the time
 * and moves it forward in one line. UTC, because every timestamp is stored in UTC (§17); the
 * business time zone is applied only where a calendar day matters.
 */
@Configuration
public class ClockConfiguration {
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
