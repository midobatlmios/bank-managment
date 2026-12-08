package com.bank.management.auth.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.TopologyInitializer;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** Task 4.1: auth-service creates the exchange it will publish to, without needing another service. */
@SpringBootTest
@ActiveProfiles("test")
class RabbitTopologyTest {
    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private TopologyInitializer topologyInitializer;

    @Autowired
    private TopicExchange eventsExchange;

    @Test
    void declaresTheEventsExchange() {
        amqpAdmin.deleteExchange(BankingTopology.EVENTS_EXCHANGE);
        topologyInitializer.run(null);

        // A temporary queue that wants every user event, like notification-service will.
        Queue queue = new AnonymousQueue();
        amqpAdmin.declareQueue(queue);
        try {
            amqpAdmin.declareBinding(BindingBuilder.bind(queue).to(eventsExchange).with("user.*"));
            rabbitTemplate.convertAndSend(BankingTopology.EVENTS_EXCHANGE, "user.registered", "hello");
            assertThat(rabbitTemplate.receiveAndConvert(queue.getName(), 5_000)).isEqualTo("hello");
        } finally {
            amqpAdmin.deleteQueue(queue.getName());
        }
    }
}
