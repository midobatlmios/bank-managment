package com.bank.management.notification.config;

import com.bank.management.common.web.messaging.EventConsumerConfiguration;
import com.bank.management.common.web.messaging.MessagingConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * notification-service and RabbitMQ (DESIGN §11). It only listens: no outbox publisher.
 *
 * <p>The shared exchanges, and the consumer side: {@code IdempotentConsumer} (each event handled
 * once) and 3 retries before the {@code .dlq}. The queue {@code notification.events} and its
 * listeners come with the first events it reads (tasks 4.7 and 4.8).
 */
@Configuration(proxyBeanMethods = false)
@Import({MessagingConfiguration.class, EventConsumerConfiguration.class})
public class NotificationMessagingConfiguration {
    /** The name each event is recorded under in {@code processed_events}. */
    public static final String CONSUMER = "notification-service";
}
