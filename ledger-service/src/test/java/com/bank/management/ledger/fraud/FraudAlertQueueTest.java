package com.bank.management.ledger.fraud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.config.LedgerMessagingConfiguration;
import com.bank.management.ledger.test.TestAccounts;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 5.8, the broker part: an event fraud-service publishes reaches {@code ledger.events} (the
 * binding), the listener runs, and a broken event ends in {@code ledger.events.dlq} after its retries.
 * Every path of what the ledger then does is in {@code FraudAlertEventsTest}.
 *
 * <p>Listeners don't start by themselves in tests. This class turns the ledger's on in a context of
 * its own, and {@code @DirtiesContext} closes that context after the class, so it can't linger and read
 * ledger.events while other test classes run.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "banking.messaging.listeners.auto-startup=true")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FraudAlertQueueTest {
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String QUEUE = LedgerMessagingConfiguration.QUEUE;
    private static final String DLQ = QUEUE + BankingTopology.DEAD_LETTER_SUFFIX;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestAccounts testAccounts;

    @BeforeEach
    void emptyQueues() {
        // fraud-service's own tests publish fraud.alert.* in bank_test too: start from empty queues.
        amqpAdmin.purgeQueue(QUEUE, false);
        amqpAdmin.purgeQueue(DLQ, false);
    }

    @Test
    void aCriticalAlertSentThroughRabbitMqFreezesTheAccount() {
        long owner = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        LedgerAccount account = testAccounts.aCustomerAccount().ownedBy(owner).create();
        long alertId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("alertId", alertId);
        payload.put("userId", owner);
        payload.put("accountId", account.getId());
        payload.put("transferRef", UUID.randomUUID().toString());
        payload.put("severity", "CRITICAL");

        send("fraud.alert.raised", payload);

        long accountId = awaitFraudFreeze(alertId);
        assertEquals(account.getId(), accountId);
    }

    @Test
    void aBrokenEventEndsInTheDeadLetterQueue() {
        // No accountId, transferRef or outcome: every retry fails the same way.
        send("fraud.alert.resolved", Map.of("alertId", 1));

        Message parked = rabbitTemplate.receive(DLQ, WAIT.toMillis());
        assertNotNull(parked, "the broken event should be parked in " + DLQ);
    }

    /** Built like the outbox publisher builds it: the envelope as JSON text, persistent. */
    private void send(String type, Map<String, Object> payload) {
        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(
                UUID.randomUUID(), type, 1, Instant.now(), "fraud-service", "fraud-alert:test", 1, payload);
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setMessageId(event.eventId().toString());
        Message message = MessageBuilder.withBody(objectMapper.writeValueAsBytes(event))
                .andProperties(properties).build();
        rabbitTemplate.send(BankingTopology.EVENTS_EXCHANGE, type, message);
    }

    private long awaitFraudFreeze(long alertId) {
        Instant deadline = Instant.now().plus(WAIT);
        while (Instant.now().isBefore(deadline)) {
            Long accountId = jdbcTemplate.query(
                    "SELECT account_id FROM account_freezes WHERE type = 'FRAUD' AND external_ref = ?",
                    rs -> rs.next() ? rs.getLong(1) : null,
                    Long.toString(alertId));
            if (accountId != null) {
                return accountId;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return fail("no FRAUD freeze for alert " + alertId + " within " + WAIT);
    }
}
