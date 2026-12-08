package com.bank.management.ledger.config;

import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.MessagingConfiguration;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * The ledger's own queue: what fraud-service decided about an alert (DESIGN §8.9, §11).
 * Nothing reads it yet; the consumer comes with fraud-service in Phase 5.
 */
@Configuration(proxyBeanMethods = false)
@Import(MessagingConfiguration.class)
public class LedgerMessagingConfiguration {
    public static final String QUEUE = "ledger.events";

    @Bean
    Declarables ledgerQueue() {
        return BankingTopology.consumerQueue(QUEUE, "fraud.alert.raised", "fraud.alert.resolved");
    }
}
