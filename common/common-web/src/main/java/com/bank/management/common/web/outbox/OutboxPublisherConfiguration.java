package com.bank.management.common.web.outbox;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Clock;
import java.time.Duration;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Importing this class turns the publisher on in a service (DESIGN §5.4). The timer itself follows
 * {@code banking.jobs.scheduling-enabled}, like every other job, so it never fires in tests.
 */
@Configuration(proxyBeanMethods = false)
public class OutboxPublisherConfiguration {
    private static final Duration CONFIRM_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    OutboxPublisher outboxPublisher(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            RabbitTemplate rabbitTemplate,
            ObjectProvider<Clock> clock,
            MeterRegistry meterRegistry,
            ObjectProvider<Propagator> propagator) {
        return new OutboxPublisher(
                jdbcTemplate,
                transactionManager,
                rabbitTemplate,
                clock.getIfAvailable(Clock::systemUTC),
                meterRegistry,
                propagator.getIfAvailable(() -> Propagator.NOOP),
                CONFIRM_TIMEOUT);
    }
}
