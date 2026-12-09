package com.bank.management.notification.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.EventConsumerConfiguration;
import com.bank.management.common.web.messaging.IdempotentConsumer;
import com.bank.management.notification.config.NotificationMessagingConfiguration;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 4.6: {@link IdempotentConsumer} and the retry → {@code .dlq} settings, on a real RabbitMQ
 * (virtual host {@code bank_test}) and the real {@code notification_test} schema.
 *
 * <p>A test-only queue and listener stand in for the real ones (tasks 4.7, 4.8). Its "effect" is one
 * row in {@code notifications}, so we can count how many times an event really took effect.
 * Really commits, so not @Transactional; each test uses its own user id.
 */
@SpringBootTest
@ActiveProfiles("test")
class IdempotentConsumerTest {
    private static final String QUEUE = "notification.test-events";
    private static final String DEAD_LETTER_QUEUE = QUEUE + BankingTopology.DEAD_LETTER_SUFFIX;
    private static final String ROUTING_KEY = "test.idempotent";
    private static final String CONSUMER = NotificationMessagingConfiguration.CONSUMER;
    private static final Duration WAIT = Duration.ofSeconds(10);

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IdempotentConsumer idempotentConsumer;

    @Autowired
    private TestListener listener;

    /** What an earlier run left in RabbitMQ must not make a test pass or fail. */
    @BeforeEach
    void emptyQueues() {
        amqpAdmin.purgeQueue(QUEUE, false);
        amqpAdmin.purgeQueue(DEAD_LETTER_QUEUE, false);
    }

    @Test
    void sameEventDeliveredTwiceTakesEffectOnce() {
        long userId = newUserId();
        EventEnvelope<Map<String, Object>> event = event(userId, "OK");

        publish(event);
        publish(event);
        // One listener thread takes the queue in order: once this third event is done, both copies
        // before it were handled too.
        EventEnvelope<Map<String, Object>> marker = event(newUserId(), "OK");
        publish(marker);
        await().atMost(WAIT).until(() -> processedRows(marker.eventId()) == 1);

        assertThat(notificationsFor(userId)).isEqualTo(1);
        assertThat(processedRows(event.eventId())).isEqualTo(1);
        // The second copy was skipped before the handler, not undone after it.
        assertThat(listener.calls(event.eventId())).isEqualTo(1);
    }

    @Test
    void failingHandlerEndsInTheDeadLetterQueue() throws Exception {
        long userId = newUserId();
        EventEnvelope<Map<String, Object>> event = event(userId, "ALWAYS_FAIL");

        publish(event);

        Message dead = rabbitTemplate.receive(DEAD_LETTER_QUEUE, WAIT.toMillis());
        assertThat(dead).as("a message in %s", DEAD_LETTER_QUEUE).isNotNull();
        JsonNode body = objectMapper.readTree(new String(dead.getBody(), StandardCharsets.UTF_8));
        assertThat(body.get("eventId").asString()).isEqualTo(event.eventId().toString());
        // The first try, then the 3 retries.
        assertThat(listener.calls(event.eventId())).isEqualTo(1 + EventConsumerConfiguration.MAX_RETRIES);
        // Every try rolled back: its effect and the processed row, so nothing is half done.
        assertThat(notificationsFor(userId)).isZero();
        assertThat(processedRows(event.eventId())).isZero();
        assertThat(rabbitTemplate.receive(QUEUE)).isNull();
    }

    /** A passing problem (a deadlock, a lost connection) fixes itself on retry, with no double effect. */
    @Test
    void handlerThatFailsOnceSucceedsOnRetry() {
        long userId = newUserId();
        EventEnvelope<Map<String, Object>> event = event(userId, "FAIL_ONCE");

        publish(event);

        await().atMost(WAIT).until(() -> processedRows(event.eventId()) == 1);
        assertThat(listener.calls(event.eventId())).isEqualTo(2);
        assertThat(notificationsFor(userId)).isEqualTo(1);
        assertThat(rabbitTemplate.receive(DEAD_LETTER_QUEUE)).isNull();
    }

    /**
     * Two copies handled at the very same moment (two instances, or a redelivery while the first is
     * still running). Both pass the "already processed?" check before either has saved anything; the
     * primary key of processed_events lets only one finish, and the other one's effect rolls back.
     */
    @Test
    void twoCopiesAtTheSameMomentTakeEffectOnce() throws Exception {
        long userId = newUserId();
        Message message = toMessage(event(userId, "OK"));
        CyclicBarrier bothPassedTheCheck = new CyclicBarrier(2);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> results = threads.invokeAll(List.of(
                    () -> idempotentConsumer.process("test-race", message, e -> {
                        waitAtBarrier(bothPassedTheCheck);
                        insertNotification(e);
                    }),
                    () -> idempotentConsumer.process("test-race", message, e -> {
                        waitAtBarrier(bothPassedTheCheck);
                        insertNotification(e);
                    })),
                    30, TimeUnit.SECONDS);

            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(true, false);
        } finally {
            threads.shutdownNow();
        }
        assertThat(notificationsFor(userId)).isEqualTo(1);
    }

    @Test
    void anEventAlreadyProcessedIsSkippedWithoutCallingTheHandler() {
        EventEnvelope<Map<String, Object>> event = event(newUserId(), "OK");
        AtomicInteger calls = new AtomicInteger();

        assertThat(idempotentConsumer.process("test-direct", event, e -> calls.incrementAndGet())).isTrue();
        assertThat(idempotentConsumer.process("test-direct", event, e -> calls.incrementAndGet())).isFalse();
        // Another consumer has its own row: it still handles the event.
        assertThat(idempotentConsumer.process("test-other", event, e -> calls.incrementAndGet())).isTrue();

        assertThat(calls).hasValue(2);
    }

    private EventEnvelope<Map<String, Object>> event(long userId, String mode) {
        return new EventEnvelope<>(UUID.randomUUID(), ROUTING_KEY, 1, Instant.now(), "test",
                "user:" + userId, 1, Map.of("userId", userId, "mode", mode));
    }

    /** Built like the outbox publisher builds it: the envelope as JSON text. */
    private Message toMessage(EventEnvelope<?> event) {
        return MessageBuilder.withBody(objectMapper.writeValueAsBytes(event))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setMessageId(event.eventId().toString())
                .build();
    }

    private void publish(EventEnvelope<?> event) {
        rabbitTemplate.send(BankingTopology.EVENTS_EXCHANGE, ROUTING_KEY, toMessage(event));
    }

    private long newUserId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }

    private int notificationsFor(long userId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE user_id = ?", Integer.class, userId);
    }

    private int processedRows(UUID eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM processed_events WHERE event_id = ?", Integer.class, eventId.toString());
    }

    private void insertNotification(EventEnvelope<JsonNode> event) {
        jdbcTemplate.update(
                "INSERT INTO notifications (user_id, type, title, message, created_at) VALUES (?, 'TEST', ?, ?, ?)",
                event.payload().get("userId").asLong(), "Test", event.eventId().toString(),
                Timestamp.from(Instant.now()));
    }

    private static void waitAtBarrier(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** The stand-in consumer: its effect is a notification row, and "mode" tells it to fail. */
    static class TestListener {
        private final IdempotentConsumer idempotentConsumer;
        private final JdbcTemplate jdbcTemplate;
        private final Map<UUID, AtomicInteger> calls = new ConcurrentHashMap<>();

        TestListener(IdempotentConsumer idempotentConsumer, JdbcTemplate jdbcTemplate) {
            this.idempotentConsumer = idempotentConsumer;
            this.jdbcTemplate = jdbcTemplate;
        }

        @RabbitListener(queues = QUEUE)
        void receive(Message message) {
            idempotentConsumer.process(CONSUMER, message, this::handle);
        }

        private void handle(EventEnvelope<JsonNode> event) {
            int call = calls.computeIfAbsent(event.eventId(), id -> new AtomicInteger()).incrementAndGet();
            // The effect first, then the failure: the rollback must remove it.
            jdbcTemplate.update(
                    "INSERT INTO notifications (user_id, type, title, message, created_at) "
                            + "VALUES (?, 'TEST', 'Test', ?, ?)",
                    event.payload().get("userId").asLong(), event.eventId().toString(),
                    Timestamp.from(Instant.now()));
            String mode = event.payload().get("mode").asString();
            if (mode.equals("ALWAYS_FAIL") || (mode.equals("FAIL_ONCE") && call == 1)) {
                throw new IllegalStateException("handler failed on purpose, call " + call);
            }
        }

        int calls(UUID eventId) {
            AtomicInteger count = calls.get(eventId);
            return count == null ? 0 : count.get();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestQueueConfiguration {
        /** Declared like a real consumer queue, so it has the real dead-letter settings. */
        @Bean
        Declarables testQueue() {
            return BankingTopology.consumerQueue(QUEUE, ROUTING_KEY);
        }

        @Bean
        TestListener testListener(IdempotentConsumer idempotentConsumer, JdbcTemplate jdbcTemplate) {
            return new TestListener(idempotentConsumer, jdbcTemplate);
        }
    }
}
