package com.bank.management.fraud.config;

import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.EventConsumerConfiguration;
import com.bank.management.common.web.messaging.MessagingConfiguration;
import com.bank.management.common.web.outbox.OutboxPublisherConfiguration;
import com.bank.management.fraud.outcome.TransferOutcomeHandler;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * fraud-service and RabbitMQ (DESIGN §9, §11).
 *
 * <p><b>Out:</b> {@link OutboxPublisherConfiguration} publishes {@code fraud.alert.*} from the
 * outbox table, every second (§5.4).
 *
 * <p><b>In:</b> its own queue, {@code fraud.events}, with how each transfer ended, read by
 * {@code FraudEventListener}. {@link EventConsumerConfiguration} handles each event once and moves a
 * failing one to {@code fraud.events.dlq} after 3 retries (§5.5).
 */
@Configuration(proxyBeanMethods = false)
@Import({MessagingConfiguration.class, OutboxPublisherConfiguration.class, EventConsumerConfiguration.class})
public class FraudMessagingConfiguration {
    public static final String QUEUE = "fraud.events";

    /** The name each event is recorded under in {@code processed_events}. */
    public static final String CONSUMER = "fraud-service";

    /** Feed {@code transfer_outcomes}, which the NEW_DESTINATION and REPEATED_FAILURES rules read. */
    @Bean
    Declarables fraudQueue() {
        String[] routingKeys = TransferOutcomeHandler.STATUS_BY_EVENT.keySet().stream().sorted().toArray(String[]::new);
        return BankingTopology.consumerQueue(QUEUE, routingKeys);
    }
}
