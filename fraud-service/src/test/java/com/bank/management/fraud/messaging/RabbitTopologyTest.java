package com.bank.management.fraud.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.TopologyInitializer;
import com.bank.management.fraud.config.FraudMessagingConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 5.1: fraud-service creates its own queue at startup, bound to the three transfer outcomes.
 *
 * <p>These tests read the raw queue, so fraud's listener (task 5.4) must not take the messages first.
 * {@code banking.messaging.listeners.auto-startup} keeps it off when the context starts, but that is not
 * enough: Spring Framework 7 <i>pauses</i> a cached test context when another test class needs a
 * different one, and restarts it with {@code start()} when it is reused, which starts every listener.
 * So each test stops this context's listeners first.
 */
@SpringBootTest
@ActiveProfiles("test")
class RabbitTopologyTest {
    private static final String QUEUE = FraudMessagingConfiguration.QUEUE;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private TopologyInitializer topologyInitializer;

    @Autowired
    private RabbitListenerEndpointRegistry listeners;

    /** Start from nothing, as on a fresh RabbitMQ, and prove the service declares it all itself. */
    @BeforeEach
    void declareFromScratch() {
        listeners.getListenerContainers().forEach(container -> container.stop());
        amqpAdmin.deleteQueue(QUEUE);
        amqpAdmin.deleteQueue(QUEUE + BankingTopology.DEAD_LETTER_SUFFIX);
        topologyInitializer.run(null);
    }

    /** Leave the queue empty for the next test class. */
    @AfterEach
    void emptyQueue() {
        amqpAdmin.purgeQueue(QUEUE, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"transfer.completed", "transfer.failed", "transfer.rejected"})
    void receivesTransferOutcomes(String routingKey) {
        rabbitTemplate.convertAndSend(BankingTopology.EVENTS_EXCHANGE, routingKey, "hello");

        assertThat(rabbitTemplate.receiveAndConvert(QUEUE, 5_000)).isEqualTo("hello");
    }

    /** The other events are for other services: fraud's queue must not fill up with them. */
    @ParameterizedTest
    @ValueSource(strings = {"transfer.held", "fraud.alert.raised", "user.registered"})
    void ignoresOtherEvents(String routingKey) {
        rabbitTemplate.convertAndSend(BankingTopology.EVENTS_EXCHANGE, routingKey, "not for fraud");

        assertThat(rabbitTemplate.receiveAndConvert(QUEUE, 500)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"fraud.events", "fraud.events.dlq"})
    void queuesAreDeclared(String queue) {
        assertThat(amqpAdmin.getQueueProperties(queue)).isNotNull();
    }
}
