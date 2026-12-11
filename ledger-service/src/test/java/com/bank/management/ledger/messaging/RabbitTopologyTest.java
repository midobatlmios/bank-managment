package com.bank.management.ledger.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.TopologyInitializer;
import com.bank.management.ledger.config.LedgerMessagingConfiguration;
import com.rabbitmq.client.GetResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 4.1: the topology from DESIGN §11, on a real RabbitMQ (virtual host {@code bank_test}).
 * We send real messages instead of only reading the configuration: a wrong binding or
 * dead-letter key looks fine in code and simply loses messages.
 *
 * <p>These tests read the raw queue, so the ledger's listener (task 5.8) must not take the messages
 * first. {@code banking.messaging.listeners.auto-startup} keeps it off when the context starts, but
 * Spring Framework 7 restarts a paused cached test context with {@code start()}, which starts every
 * listener. So each test stops this context's listeners first.
 */
@SpringBootTest
@ActiveProfiles("test")
class RabbitTopologyTest {
    private static final String QUEUE = LedgerMessagingConfiguration.QUEUE;
    private static final String DEAD_LETTER_QUEUE = QUEUE + ".dlq";
    private static final long WAIT_MS = 5_000;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private TopologyInitializer topologyInitializer;

    @Autowired
    private RabbitListenerEndpointRegistry listeners;

    /** Start from nothing, so what an earlier run left in RabbitMQ can't make a test pass. */
    @BeforeEach
    void recreateTopology() {
        listeners.getListenerContainers().forEach(container -> container.stop());
        amqpAdmin.deleteQueue(QUEUE);
        amqpAdmin.deleteQueue(DEAD_LETTER_QUEUE);
        amqpAdmin.deleteExchange(BankingTopology.EVENTS_EXCHANGE);
        amqpAdmin.deleteExchange(BankingTopology.DEAD_LETTER_EXCHANGE);
        topologyInitializer.run(null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"fraud.alert.raised", "fraud.alert.resolved"})
    void fraudAlertsReachTheLedgerQueue(String routingKey) {
        publish(routingKey, "alert");

        assertThat(receive(QUEUE)).isEqualTo("alert");
    }

    /** The ledger produces transfer events; it must not get its own events back. */
    @Test
    void otherEventsDoNotReachTheLedgerQueue() {
        publish("transfer.completed", "not for the ledger");
        // Same channel order: once this second message has arrived, the first one was handled too.
        publish("fraud.alert.raised", "for the ledger");

        assertThat(receive(QUEUE)).isEqualTo("for the ledger");
        assertThat(rabbitTemplate.receive(QUEUE)).isNull();
    }

    @Test
    void rejectedMessageGoesToTheDeadLetterQueue() {
        publish("fraud.alert.raised", "broken");

        rejectNextMessage();

        assertThat(receive(DEAD_LETTER_QUEUE)).isEqualTo("broken");
        assertThat(rabbitTemplate.receive(QUEUE)).isNull();
    }

    private void publish(String routingKey, String body) {
        rabbitTemplate.convertAndSend(BankingTopology.EVENTS_EXCHANGE, routingKey, body);
    }

    private String receive(String queue) {
        Message message = rabbitTemplate.receive(queue, WAIT_MS);
        assertThat(message).as("a message in %s", queue).isNotNull();
        return new String(message.getBody(), StandardCharsets.UTF_8);
    }

    /** What a consumer does after its last retry: "no, and don't give it to me again". */
    private void rejectNextMessage() {
        Boolean rejected = rabbitTemplate.execute(channel -> {
            long deadline = System.nanoTime() + WAIT_MS * 1_000_000;
            while (System.nanoTime() < deadline) {
                GetResponse response = channel.basicGet(QUEUE, false);
                if (response != null) {
                    channel.basicReject(response.getEnvelope().getDeliveryTag(), false);
                    return true;
                }
                Thread.sleep(20);
            }
            return false;
        });
        assertThat(rejected).as("a message to reject in %s", QUEUE).isTrue();
    }
}
