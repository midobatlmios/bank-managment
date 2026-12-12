package com.bank.management.ledger.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.TopologyInitializer;
import com.bank.management.common.web.outbox.OutboxPublisher;
import com.bank.management.common.web.outbox.OutboxService;
import com.bank.management.ledger.test.TestClock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 4.2: the outbox publisher from common-web, on the real MySQL and the real RabbitMQ.
 * It lives here because common-web has no database. These tests really commit: the publisher
 * must see rows that another transaction wrote. The timer is off; each test calls the publisher.
 */
@SpringBootTest
@ActiveProfiles("test")
class OutboxPublisherTest {
    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    @Autowired
    private OutboxPublisher publisher;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private TopologyInitializer topologyInitializer;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private Tracer tracer;

    @Autowired
    private Propagator propagator;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestClock clock;

    private Queue queue;

    @BeforeEach
    void setUp() {
        clock.pinAt(NOW);
        jdbcTemplate.update("DELETE FROM outbox_events");
        topologyInitializer.run(null);
        // Not an AnonymousQueue: that one deletes itself after the first receive().
        queue = QueueBuilder.nonDurable("test.outbox." + UUID.randomUUID()).exclusive().build();
        amqpAdmin.declareQueue(queue);
        bindQueue();
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM outbox_events");
        amqpAdmin.deleteQueue(queue.getName());
        topologyInitializer.run(null);
    }

    /** The "Done when" of the task. */
    @Test
    void pendingEventsArePublishedInOrderAndBecomeSent() {
        List<String> ids = addEvents(3);

        assertThat(publisher.publishPending()).isEqualTo(3);

        for (String id : ids) {
            Message message = rabbitTemplate.receive(queue.getName(), 5_000);
            assertThat(message).isNotNull();
            assertThat(message.getMessageProperties().getMessageId()).isEqualTo(id);
            assertThat(message.getMessageProperties().getReceivedRoutingKey()).isEqualTo("transfer.completed");
            assertThat(message.getMessageProperties().getReceivedDeliveryMode())
                    .isEqualTo(MessageDeliveryMode.PERSISTENT);
            assertThat(objectMapper.readTree(message.getBody()).get("eventId").asString()).isEqualTo(id);
            assertThat(status(id)).isEqualTo("SENT");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT sent_at IS NOT NULL FROM outbox_events WHERE event_id = ?", Boolean.class, id)).isTrue();
        }

        assertThat(publisher.publishPending()).as("a SENT row is not sent again").isZero();
        assertThat(rabbitTemplate.receive(queue.getName())).isNull();
    }

    /** Task 6.9: the batch size is a setting. */
    @Test
    void aRunSendsAtMostOneBatch() {
        addEvents(5);
        OutboxPublisher smallBatches = publisherWith(rabbitTemplate, 3);

        assertThat(smallBatches.publishPending()).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE status = 'PENDING'", Integer.class)).isEqualTo(2);
        assertThat(smallBatches.publishPending()).as("the next run takes the rest").isEqualTo(2);
    }

    @Test
    void theBatchSizeMustBeSensible() {
        assertThatThrownBy(() -> publisherWith(rabbitTemplate, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("banking.outbox.batch-size");
        assertThatThrownBy(() -> publisherWith(rabbitTemplate, 1_001))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * Task 6.9: with the old index (status, next_attempt_at, id), MySQL walked the table in primary key
     * order from its first row and read every SENT row before the PENDING ones (357,098 rows, 4 s per
     * batch, on the dev database). With (status, id) it starts at the first PENDING row and stops after
     * one batch, even with a big backlog: no reading of every PENDING row, no sort.
     */
    @Test
    void withABacklogTheBatchQueryReadsOnlyOneBatch() {
        // Like the table after a busy day: 5,000 old SENT rows (lower ids), then a backlog of 1,000.
        Timestamp earlier = Timestamp.from(NOW.minus(Duration.ofHours(1)));
        insertRows("SENT", 100, 50, earlier);
        insertRows("PENDING", 100, 10, null);
        jdbcTemplate.execute("ANALYZE TABLE outbox_events");

        // The publisher's query (OutboxPublisher.lockBatch), without the lock clause EXPLAIN doesn't need.
        String plan = String.join("\n", jdbcTemplate.queryForList(
                """
                EXPLAIN ANALYZE
                SELECT id, event_id, event_type, routing_key, payload, attempts, created_at, trace_context
                FROM outbox_events FORCE INDEX (idx_outbox_pending)
                WHERE status = 'PENDING' AND next_attempt_at <= ?
                ORDER BY id
                LIMIT 100
                """,
                String.class, Timestamp.from(NOW)));

        assertThat(plan)
                .as("starts at the PENDING rows, in id order, and reads one batch: %s", plan)
                .contains("using idx_outbox_pending")
                .doesNotContain("using PRIMARY")
                .doesNotContain("Sort")
                .containsPattern("using idx_outbox_pending.*actual time=[0-9.]+\\.\\.[0-9.]+ rows=100 loops=1");
    }

    /** {@code first} x {@code second} outbox rows in one statement (a recursive CTE counts 0..first-1). */
    private void insertRows(String status, int first, int second, Timestamp sentAt) {
        Timestamp due = Timestamp.from(NOW.minus(Duration.ofMinutes(1)));
        jdbcTemplate.update(
                """
                INSERT INTO outbox_events (event_id, aggregate_type, aggregate_id, aggregate_version, event_type,
                    routing_key, payload, status, attempts, next_attempt_at, created_at, sent_at)
                WITH RECURSIVE n (i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < ?)
                SELECT UUID(), 'test', CONCAT(a.i, '-', b.i), 1, 'transfer.completed', 'transfer.completed', '{}',
                    ?, 0, ?, ?, ?
                FROM n a JOIN n b ON b.i < ?
                """,
                first - 1, status, due, due, sentAt, second);
    }

    @Test
    void publishLagIsTheTimeFromWritingToConfirm() {
        Timer lag = meterRegistry.get("outbox.publish.lag").timer();
        long before = lag.count();
        double totalBefore = lag.totalTime(TimeUnit.SECONDS);
        addEvents(2);
        clock.advance(Duration.ofSeconds(3));

        assertThat(publisher.publishPending()).isEqualTo(2);

        // One sample per confirmed event, each 3 seconds: written at NOW, confirmed at NOW + 3 s.
        assertThat(lag.count()).isEqualTo(before + 2);
        assertThat(lag.totalTime(TimeUnit.SECONDS) - totalBefore).isEqualTo(6.0);
    }

    @Test
    void anEventWrittenInsideATraceIsPublishedInTheSameTrace() {
        Span request = tracer.nextSpan().name("POST /api/transfers").start();
        try (Tracer.SpanInScope scope = tracer.withSpan(request)) {
            addEvents(1);
        } finally {
            request.end();
        }
        assertThat(jdbcTemplate.queryForObject("SELECT trace_context FROM outbox_events", String.class))
                .startsWith("traceparent=00-" + request.context().traceId() + "-" + request.context().spanId());

        // Published later, from no trace at all: like the real timer thread.
        assertThat(publisher.publishPending()).isEqualTo(1);

        Message message = rabbitTemplate.receive(queue.getName(), 5_000);
        assertThat(message).isNotNull();
        String traceparent = message.getMessageProperties().getHeader("traceparent");
        // 00-<trace id>-<span id>-<flags>: same trace, but the span is the new "publish" span, so a
        // consumer's span hangs under it, under the request.
        String[] parts = traceparent.split("-");
        assertThat(parts[1]).isEqualTo(request.context().traceId());
        assertThat(parts[2]).isNotEqualTo(request.context().spanId());
    }

    @Test
    void anEventWrittenOutsideAnyTraceIsPublishedWithoutATraceHeader() {
        assertThat(tracer.currentSpan()).isNull();
        addEvents(1);

        assertThat(publisher.publishPending()).isEqualTo(1);

        Message message = rabbitTemplate.receive(queue.getName(), 5_000);
        assertThat(message).isNotNull();
        assertThat(message.getMessageProperties().getHeaders()).doesNotContainKey("traceparent");
    }

    /** ledger-service sets banking.outbox.batch-size to 500 (task 6.9): the wired publisher uses it. */
    @Test
    void theLedgerPublishesBatchesOf500() {
        addEvents(505);

        assertThat(publisher.publishPending()).isEqualTo(500);
        assertThat(publisher.publishPending()).isEqualTo(5);
    }

    @Test
    void gaugeShowsHowManyEventsWait() {
        addEvents(2);
        assertThat(meterRegistry.get("outbox.pending").gauge().value()).isEqualTo(2);

        publisher.publishPending();
        assertThat(meterRegistry.get("outbox.pending").gauge().value()).isZero();
    }

    /** RabbitMQ is there but says no (the exchange is gone): wait longer, then try again. */
    @Test
    void refusedEventIsRetriedAfterABackoff() {
        String id = addEvents(1).get(0);
        amqpAdmin.deleteExchange(BankingTopology.EVENTS_EXCHANGE);

        assertThat(publisher.publishPending()).isZero();
        assertThat(status(id)).isEqualTo("PENDING");
        assertThat(attempts(id)).isEqualTo(1);

        topologyInitializer.run(null);
        bindQueue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(publisher.publishPending()).as("the 2 s backoff is not over").isZero();

        clock.advance(Duration.ofSeconds(1));
        assertThat(publisher.publishPending()).isEqualTo(1);
        assertThat(status(id)).isEqualTo("SENT");
    }

    @Test
    void eventBecomesFailedAfterTenRefusals() {
        String id = addEvents(1).get(0);
        amqpAdmin.deleteExchange(BankingTopology.EVENTS_EXCHANGE);
        double failedBefore = meterRegistry.get("outbox.failed").counter().count();

        for (int attempt = 1; attempt <= 9; attempt++) {
            publisher.publishPending();
            assertThat(attempts(id)).isEqualTo(attempt);
            assertThat(status(id)).isEqualTo("PENDING");
            clock.advance(Duration.ofMinutes(5)); // the longest backoff
        }
        publisher.publishPending();

        assertThat(status(id)).isEqualTo("FAILED");
        assertThat(attempts(id)).isEqualTo(10);
        assertThat(meterRegistry.get("outbox.failed").counter().count()).isEqualTo(failedBefore + 1);

        clock.advance(Duration.ofDays(1));
        publisher.publishPending();
        assertThat(attempts(id)).as("nobody retries a FAILED event").isEqualTo(10);
    }

    /** However long RabbitMQ is down, no event may become FAILED because of it. */
    @Test
    void outageDoesNotCountAsAnAttempt() {
        String id = addEvents(1).get(0);
        CachingConnectionFactory nobodyThere = new CachingConnectionFactory("127.0.0.1", 1);
        nobodyThere.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        try {
            OutboxPublisher cutOff = publisherWith(new RabbitTemplate(nobodyThere));
            for (int run = 0; run < 12; run++) {
                assertThat(cutOff.publishPending()).isZero();
            }
        } finally {
            nobodyThere.destroy();
        }
        assertThat(status(id)).isEqualTo("PENDING");
        assertThat(attempts(id)).isZero();

        assertThat(publisher.publishPending()).as("RabbitMQ is back").isEqualTo(1);
    }

    /** The message left, the connection is fine, but no confirm comes: not SENT, and not counted. */
    @Test
    void eventWithoutAConfirmStaysPending() {
        String id = addEvents(1).get(0);
        OutboxPublisher unanswered = publisherWith(new RabbitTemplate(rabbitTemplate.getConnectionFactory()) {
            @Override
            public void send(String exchange, String routingKey, Message message, CorrelationData correlation) {
                // Swallowed: RabbitMQ never sees it, so it never confirms.
            }
        });

        assertThat(unanswered.publishPending()).isZero();

        assertThat(status(id)).isEqualTo("PENDING");
        assertThat(attempts(id)).isZero();
    }

    /**
     * While a batch is locked and waiting for RabbitMQ: a payment can still write its event (no gap
     * locks), and a second instance takes that new event but not the locked ones.
     */
    @Test
    void publishingBlocksNeitherNewEventsNorASecondInstance() {
        addEvents(3);
        AtomicInteger sentBySecond = new AtomicInteger(-1);
        List<String> newIds = new ArrayList<>();
        OutboxPublisher first = publisherWith(new RabbitTemplate(rabbitTemplate.getConnectionFactory()) {
            @Override
            public <T> T invoke(OperationsCallback<T> action) {
                // We are inside the first publisher's transaction. Do the rest on another thread,
                // so it gets its own database connection, like another request or instance would.
                CompletableFuture.runAsync(() -> {
                    newIds.addAll(addEvents(1));
                    sentBySecond.set(publisher.publishPending());
                }).orTimeout(10, TimeUnit.SECONDS).join();
                return super.invoke(action);
            }
        });

        assertThat(first.publishPending()).isEqualTo(3);

        assertThat(sentBySecond).hasValue(1);
        assertThat(status(newIds.get(0))).isEqualTo("SENT");
        for (int i = 0; i < 4; i++) {
            assertThat(rabbitTemplate.receive(queue.getName(), 5_000)).isNotNull();
        }
        assertThat(rabbitTemplate.receive(queue.getName())).as("nothing was sent twice").isNull();
    }

    /** Without confirms no row would ever become SENT: better to stop at startup. */
    @Test
    void refusesToStartWithoutPublisherConfirms() {
        ConnectionFactory noConfirms = new CachingConnectionFactory("127.0.0.1", 1);

        assertThatThrownBy(() -> publisherWith(new RabbitTemplate(noConfirms)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("publisher-confirm-type");
    }

    private OutboxPublisher publisherWith(RabbitTemplate template) {
        return publisherWith(template, OutboxPublisher.DEFAULT_BATCH_SIZE);
    }

    private OutboxPublisher publisherWith(RabbitTemplate template, int batchSize) {
        return new OutboxPublisher(jdbcTemplate, transactionManager, template, clock,
                new SimpleMeterRegistry(), propagator, Duration.ofSeconds(2), batchSize);
    }

    private void bindQueue() {
        amqpAdmin.declareBinding(BindingBuilder.bind(queue)
                .to(BankingTopology.eventsExchange()).with("transfer.completed"));
    }

    private List<String> addEvents(int count) {
        List<String> ids = new ArrayList<>();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            for (int i = 0; i < count; i++) {
                UUID id = UUID.randomUUID();
                outboxService.add(new EventEnvelope<>(id, "transfer.completed", 1, NOW, "ledger-service",
                        "transfer:" + (i + 1), 1, Map.of("transferRef", "ref-" + i)));
                ids.add(id.toString());
            }
        });
        return ids;
    }

    private String status(String eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM outbox_events WHERE event_id = ?", String.class, eventId);
    }

    private int attempts(String eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT attempts FROM outbox_events WHERE event_id = ?", Integer.class, eventId);
    }
}
