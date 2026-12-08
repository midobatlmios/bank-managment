package com.bank.management.common.web.messaging;

import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The two shared exchanges (DESIGN §11). Every service that uses RabbitMQ imports this.
 *
 * <p>Every service declares them, because none may depend on another one starting first.
 * Declaring an exchange that already exists with the same settings does nothing. Queues are
 * different: each belongs to one consumer, so only that service declares it.
 */
@Configuration(proxyBeanMethods = false)
public class MessagingConfiguration {

    @Bean
    TopicExchange eventsExchange() {
        return BankingTopology.eventsExchange();
    }

    @Bean
    DirectExchange deadLetterExchange() {
        return BankingTopology.deadLetterExchange();
    }

    @Bean
    TopologyInitializer topologyInitializer(AmqpAdmin amqpAdmin) {
        return new TopologyInitializer(amqpAdmin);
    }
}
