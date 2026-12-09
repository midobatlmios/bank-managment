package com.bank.management.notification.directory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.notification.config.NotificationMessagingConfiguration;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 4.7, the whole way: {@code user.*} events published to {@code banking.events} (virtual host
 * {@code bank_test}) → {@code notification.events} → listener → {@code user_directory}.
 * Built like auth-service builds them (UserEvents): aggregate {@code user:<id>}, the user's version.
 */
@SpringBootTest
@ActiveProfiles("test")
class UserDirectoryEventsTest {
    private static final Duration WAIT = Duration.ofSeconds(10);

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserDirectory userDirectory;

    private long userId;

    @BeforeEach
    void newUser() {
        userId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }

    /** The "Done when" of task 4.7. */
    @Test
    void v2ThenV1KeepsV2() {
        publish("user.updated", 2, profile("new@example.com", "EN", "EMPLOYEE"));
        UUID late = publish("user.updated", 1, profile("old@example.com", "FR", "CUSTOMER"));

        awaitHandled(late);
        assertThat(userDirectory.find(userId)).contains(
                new DirectoryUser(userId, "new@example.com", "Amina", "EN", "EMPLOYEE", "ACTIVE"));
    }

    @Test
    void registeredThenStatusChanged() {
        publish("user.registered", 0, profile("amina@example.com", "FR", "CUSTOMER"));
        UUID locked = publish("user.status-changed", 1,
                Map.of("userId", userId, "oldStatus", "ACTIVE", "newStatus", "LOCKED"));

        awaitHandled(locked);
        assertThat(userDirectory.find(userId)).contains(
                new DirectoryUser(userId, "amina@example.com", "Amina", "FR", "CUSTOMER", "LOCKED"));
    }

    /** No handler wants it yet (staff notifications come in task 4.13), so the queue isn't bound to it. */
    @Test
    void anEventNobodyHandlesDoesNotReachTheQueue() {
        UUID reconciliationFailed = publish("reconciliation.failed", 5, Map.of("runId", 1, "mismatchCount", 2));
        UUID registered = publish("user.registered", 0, profile("amina@example.com", "FR", "CUSTOMER"));

        // Same channel, same order: once the second is handled, the first was routed (or dropped).
        awaitHandled(registered);
        assertThat(processedRows(reconciliationFailed)).isZero();
    }

    private Map<String, Object> profile(String email, String language, String role) {
        return Map.of("userId", userId, "email", email, "firstName", "Amina", "language", language, "role", role);
    }

    private UUID publish(String eventType, long version, Map<String, Object> payload) {
        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(UUID.randomUUID(), eventType, 1,
                Instant.now(), "auth-service", "user:" + userId, version, payload);
        rabbitTemplate.send(BankingTopology.EVENTS_EXCHANGE, eventType,
                MessageBuilder.withBody(objectMapper.writeValueAsBytes(event))
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .setMessageId(event.eventId().toString())
                        .build());
        return event.eventId();
    }

    private void awaitHandled(UUID eventId) {
        await().atMost(WAIT).until(() -> processedRows(eventId) == 1);
    }

    private int processedRows(UUID eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM processed_events WHERE consumer = ? AND event_id = ?",
                Integer.class, NotificationMessagingConfiguration.CONSUMER, eventId.toString());
    }
}
