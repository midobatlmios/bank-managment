package com.bank.management.fraud.config;

import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.MessagingConfiguration;
import com.bank.management.common.web.outbox.OutboxPublisherConfiguration;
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
 * <p><b>In:</b> its own queue, {@code fraud.events}, with how each transfer ended. The listener comes
 * in task 5.4; the queue is declared now so that no outcome published before then is lost: RabbitMQ
 * drops an event that no queue wants, but keeps one that waits in a queue.
 */
@Configuration(proxyBeanMethods = false)
@Import({MessagingConfiguration.class, OutboxPublisherConfiguration.class})
public class FraudMessagingConfiguration {
    public static final String QUEUE = "fraud.events";

    /** The name each event will be recorded under in {@code processed_events} (task 5.4). */
    public static final String CONSUMER = "fraud-service";

    /** Feed {@code transfer_outcomes}, which the NEW_DESTINATION and REPEATED_FAILURES rules read. */
    @Bean
    Declarables fraudQueue() {
        return BankingTopology.consumerQueue(QUEUE, "transfer.completed", "transfer.failed", "transfer.rejected");
    }
}
