package com.bank.management.common.web.messaging;

import java.util.ArrayList;
import java.util.List;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;

/**
 * The names and shapes of everything we create in RabbitMQ (DESIGN §11).
 *
 * <pre>
 * producer ──► banking.events (topic) ──routing key──► ledger.events ──► consumer
 *                                                          │ rejected
 *                                                          ▼
 *                              banking.dlx (direct) ──► ledger.events.dlq
 * </pre>
 *
 * <p>In common-web because RabbitMQ refuses to declare an exchange or queue again with different
 * settings: one copy of the code means every service declares exactly the same thing.
 */
public final class BankingTopology {
    /** Every event goes here. Topic: each queue chooses the routing keys it wants. */
    public static final String EVENTS_EXCHANGE = "banking.events";

    /** Where a queue sends the messages its consumer gave up on. */
    public static final String DEAD_LETTER_EXCHANGE = "banking.dlx";

    public static final String DEAD_LETTER_SUFFIX = ".dlq";

    private BankingTopology() {
    }

    /** Durable: the exchange is still there after RabbitMQ restarts. */
    public static TopicExchange eventsExchange() {
        return ExchangeBuilder.topicExchange(EVENTS_EXCHANGE).durable(true).build();
    }

    public static DirectExchange deadLetterExchange() {
        return ExchangeBuilder.directExchange(DEAD_LETTER_EXCHANGE).durable(true).build();
    }

    /**
     * One consumer's queue, its {@code .dlq}, and the bindings.
     *
     * <p>A dead message leaves with the <b>queue's name</b> as its routing key, not the event's.
     * Two services can listen to the same event (notification and fraud both want {@code
     * transfer.completed}); with the event's key, a failure in one would also land in the other's
     * {@code .dlq}. RabbitMQ keeps the original key in the {@code x-death} header.
     *
     * @param queueName   for example {@code ledger.events}
     * @param routingKeys the events this consumer wants, for example {@code fraud.alert.raised}
     */
    public static Declarables consumerQueue(String queueName, String... routingKeys) {
        if (routingKeys.length == 0) {
            throw new IllegalArgumentException(queueName + " needs at least one routing key");
        }
        String deadLetterQueueName = queueName + DEAD_LETTER_SUFFIX;
        Queue queue = QueueBuilder.durable(queueName)
                .deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(deadLetterQueueName)
                .build();
        Queue deadLetterQueue = QueueBuilder.durable(deadLetterQueueName).build();

        List<Declarable> declarables = new ArrayList<>(List.of(queue, deadLetterQueue));
        for (String routingKey : routingKeys) {
            Binding binding = BindingBuilder.bind(queue).to(eventsExchange()).with(routingKey);
            declarables.add(binding);
        }
        declarables.add(BindingBuilder.bind(deadLetterQueue).to(deadLetterExchange()).with(deadLetterQueueName));
        return new Declarables(declarables);
    }
}
