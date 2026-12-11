package com.bank.management.common.web.messaging;

import java.time.Clock;
import java.time.Duration;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * Importing this class makes a service a consumer of events (DESIGN §5.5, §11): it gets
 * {@link IdempotentConsumer} and the listener settings below. Import {@link MessagingConfiguration}
 * too, for the exchanges.
 *
 * <p><b>A failing event:</b> tried once, then <b>retried 3 times</b> in the same consumer with a
 * growing pause (1 s, 2 s, 4 s by default), then rejected without requeue. Its queue was declared
 * with {@code banking.dlx} as dead-letter exchange ({@link BankingTopology#consumerQueue}), so
 * RabbitMQ moves it to the queue's {@code .dlq}, where a person can look at it.
 *
 * <p>Why not retry forever (RabbitMQ's default is to requeue)? A message that always fails, a
 * "poison message", would come back again and again and block every event behind it.
 *
 * <p>Why in common-web: ledger and fraud consume events too in Phase 5. Same rules everywhere, one
 * copy of the code.
 */
@Configuration(proxyBeanMethods = false)
public class EventConsumerConfiguration {
    /** Retries after the first try. Total tries = 1 + this. */
    public static final int MAX_RETRIES = 3;

    private static final double BACKOFF_MULTIPLIER = 2.0;

    @Bean
    IdempotentConsumer idempotentConsumer(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            ObjectMapper objectMapper,
            ObjectProvider<Clock> clock) {
        return new IdempotentConsumer(
                jdbcTemplate, transactionManager, objectMapper, clock.getIfAvailable(Clock::systemUTC));
    }

    /**
     * The factory every {@code @RabbitListener} uses. Same bean name as Spring Boot's, so it
     * replaces Boot's instead of sitting next to it.
     *
     * @param initialInterval the first pause; tests shorten it so a failing event doesn't take 7 s
     * @param autoStartup     whether listeners start with the service (yes, except in tests that start
     *                        them on purpose, so a test reading a raw queue doesn't race a listener)
     */
    @Bean
    SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory,
            @Value("${banking.messaging.retry.initial-interval:1s}") Duration initialInterval,
            @Value("${banking.messaging.retry.max-interval:10s}") Duration maxInterval,
            @Value("${banking.messaging.listeners.auto-startup:true}") boolean autoStartup) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setAdviceChain(retryInterceptor(initialInterval, maxInterval));
        // Also for an exception thrown outside the retry (none expected): never put it back at the
        // head of the queue, send it to the .dlq.
        factory.setDefaultRequeueRejected(false);
        factory.setAutoStartup(autoStartup);
        // Tracing (task 6.2): each delivery gets a span, a child of the traceparent the outbox publisher
        // put on the message. Boot's spring.rabbitmq.listener.simple.observation-enabled doesn't reach
        // this factory: it replaces Boot's, so it says it here.
        factory.setObservationEnabled(true);
        return factory;
    }

    static MethodInterceptor retryInterceptor(Duration initialInterval, Duration maxInterval) {
        return RetryInterceptorBuilder.stateless()
                .maxRetries(MAX_RETRIES)
                .backOffOptions(initialInterval.toMillis(), BACKOFF_MULTIPLIER, maxInterval.toMillis())
                // After the last retry: reject without requeue, so RabbitMQ dead-letters it.
                .recoverer(new RejectAndDontRequeueRecoverer())
                .build();
    }
}
