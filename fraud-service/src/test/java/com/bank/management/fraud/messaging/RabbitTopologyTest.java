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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 5.1: fraud-service creates its own queue at startup, bound to the three transfer outcomes, so
 * none is lost before its listener exists (task 5.4).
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

    /** Start from nothing, as on a fresh RabbitMQ, and prove the service declares it all itself. */
    @BeforeEach
    void declareFromScratch() {
        amqpAdmin.deleteQueue(QUEUE);
        amqpAdmin.deleteQueue(QUEUE + BankingTopology.DEAD_LETTER_SUFFIX);
        topologyInitializer.run(null);
    }

    /** No listener reads this queue yet: leave it empty for the next test class. */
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
