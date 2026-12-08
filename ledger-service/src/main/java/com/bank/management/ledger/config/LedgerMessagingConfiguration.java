package com.bank.management.ledger.config;

import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.MessagingConfiguration;
import com.bank.management.common.web.outbox.OutboxPublisherConfiguration;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * The ledger and RabbitMQ (DESIGN §11).
 *
 * <p><b>Out:</b> {@link OutboxPublisherConfiguration} publishes the ledger's events (§8.8) from the
 * outbox table, every second.
 *
 * <p><b>In:</b> the ledger's own queue, what fraud-service decided about an alert (§8.9). Nothing
 * reads it yet; the consumer comes with fraud-service in Phase 5.
 */
@Configuration(proxyBeanMethods = false)
@Import({MessagingConfiguration.class, OutboxPublisherConfiguration.class})
public class LedgerMessagingConfiguration {
    public static final String QUEUE = "ledger.events";

    @Bean
    Declarables ledgerQueue() {
        return BankingTopology.consumerQueue(QUEUE, "fraud.alert.raised", "fraud.alert.resolved");
    }
}
