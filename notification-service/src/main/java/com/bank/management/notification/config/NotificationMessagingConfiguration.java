package com.bank.management.notification.config;

import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.EventConsumerConfiguration;
import com.bank.management.common.web.messaging.MessagingConfiguration;
import com.bank.management.notification.messaging.EventHandler;
import java.util.List;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * notification-service and RabbitMQ (DESIGN §11). It only listens: no outbox publisher.
 *
 * <p>The shared exchanges, the consumer side ({@code IdempotentConsumer}, 3 retries before the
 * {@code .dlq}) and its own queue, {@code notification.events}.
 */
@Configuration(proxyBeanMethods = false)
@Import({MessagingConfiguration.class, EventConsumerConfiguration.class})
public class NotificationMessagingConfiguration {
    public static final String QUEUE = "notification.events";

    /** The name each event is recorded under in {@code processed_events}. */
    public static final String CONSUMER = "notification-service";

    /**
     * Bound to exactly the event types some {@link EventHandler} wants, so adding a handler (task
     * 4.8) is enough to receive its events. RabbitMQ drops an event no queue is bound to, and a new
     * binding only gets events published after it exists.
     */
    @Bean
    Declarables notificationQueue(List<EventHandler> handlers) {
        String[] routingKeys = handlers.stream()
                .flatMap(handler -> handler.eventTypes().stream())
                .distinct()
                .sorted()
                .toArray(String[]::new);
        return BankingTopology.consumerQueue(QUEUE, routingKeys);
    }
}
