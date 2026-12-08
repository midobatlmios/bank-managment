package com.bank.management.auth.config;

import com.bank.management.common.web.messaging.MessagingConfiguration;
import com.bank.management.common.web.outbox.OutboxPublisherConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * auth-service and RabbitMQ (DESIGN §11). It only <b>produces</b> events ({@code user.*}): it
 * declares the shared exchanges and no queue, and {@link OutboxPublisherConfiguration} publishes
 * what the outbox table holds, every second (§5.4).
 */
@Configuration(proxyBeanMethods = false)
@Import({MessagingConfiguration.class, OutboxPublisherConfiguration.class})
public class AuthMessagingConfiguration {
}
