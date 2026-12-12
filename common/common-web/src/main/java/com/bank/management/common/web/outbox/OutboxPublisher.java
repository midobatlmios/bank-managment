package com.bank.management.common.web.outbox;

import com.bank.management.common.web.messaging.BankingTopology;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends the PENDING rows of {@code outbox_events} to RabbitMQ (DESIGN §5.4). {@link OutboxService}
 * writes the rows; this class is the other half.
 *
 * <p><b>At least once.</b> A row becomes SENT only after RabbitMQ has <i>confirmed</i> the message. If
 * the service dies between the confirm and the commit, the row is still PENDING and is sent again.
 * A duplicate is possible, a lost event is not, so consumers must ignore an event id they have seen.
 *
 * <p><b>READ COMMITTED</b>, not MySQL's default: with REPEATABLE READ, {@code FOR UPDATE} also locks
 * the gaps between the rows, and a transfer adding its own outbox row would wait until RabbitMQ has
 * answered us. A slow broker must never slow down a payment.
 *
 * <p><b>No ShedLock.</b> {@code SKIP LOCKED} is enough: a second instance skips the rows this one is
 * sending and takes the next ones.
 *
 * <p><b>Tracing (task 6.2).</b> Each event carries the trace of the request that wrote it
 * ({@link TraceContext}). Sending it opens a short "publish" span inside that trace and puts the span's
 * {@code traceparent} on the message, so the consumers continue the same trace. Spring's own
 * RabbitTemplate observation stays off: it would take the timer's context, not the event's.
 */
public class OutboxPublisher {
    /** Events per batch when {@code banking.outbox.batch-size} is not set. */
    public static final int DEFAULT_BATCH_SIZE = 100;
    /** A batch's rows stay locked until RabbitMQ has answered them all: keep that short. */
    static final int MAX_BATCH_SIZE = 1_000;
    static final int MAX_ATTEMPTS = 10;
    static final Duration MAX_BACKOFF = Duration.ofMinutes(5);

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transaction;
    private final RabbitTemplate rabbitTemplate;
    private final Clock clock;
    private final Duration confirmTimeout;
    private final Counter failedCounter;
    private final Timer publishLag;
    private final Propagator propagator;
    private final int batchSize;

    /** True while RabbitMQ is unreachable, to log it once and not every second. */
    private volatile boolean brokerDown;

    public OutboxPublisher(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            RabbitTemplate rabbitTemplate,
            Clock clock,
            MeterRegistry meterRegistry,
            Propagator propagator,
            Duration confirmTimeout,
            int batchSize) {
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "banking.outbox.batch-size must be between 1 and " + MAX_BATCH_SIZE + ", not " + batchSize);
        }
        if (!rabbitTemplate.getConnectionFactory().isPublisherConfirms()) {
            // Without confirms no answer would ever come, and no row would ever become SENT.
            throw new IllegalStateException(
                    "The outbox publisher needs spring.rabbitmq.publisher-confirm-type=correlated");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.rabbitTemplate = rabbitTemplate;
        this.clock = clock;
        this.confirmTimeout = confirmTimeout;
        this.propagator = propagator;
        this.batchSize = batchSize;
        // Micrometer names use dots; Prometheus shows them as outbox_pending and outbox_failed_total.
        Gauge.builder("outbox.pending", this, OutboxPublisher::countPending)
                .description("Events waiting to be published")
                .register(meterRegistry);
        this.failedCounter = Counter.builder("outbox.failed")
                .description("Events given up after " + MAX_ATTEMPTS + " attempts")
                .register(meterRegistry);
        // outbox_publish_lag_seconds: from the moment the event was written (inside the business
        // transaction) to RabbitMQ's confirm. It shows how late consumers hear about things (§14).
        this.publishLag = Timer.builder("outbox.publish.lag")
                .description("Time from writing an event to RabbitMQ confirming it")
                .publishPercentiles(0.5, 0.95, 0.99)
                .publishPercentileHistogram()
                .register(meterRegistry);
    }

    /**
     * One batch. {@code fixedDelay} counts from the end of the previous run, so runs never overlap.
     *
     * @return how many events became SENT
     */
    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.SECONDS)
    public int publishPending() {
        Connection connection;
        try {
            // First, before locking anything: if RabbitMQ is down there is nothing to do.
            connection = rabbitTemplate.getConnectionFactory().createConnection();
        } catch (AmqpException exception) {
            reportBrokerDown(exception.getMessage());
            return 0;
        }
        if (brokerDown) {
            brokerDown = false;
            log.info("RabbitMQ is reachable again, publishing continues");
        }
        Integer sent = transaction.execute(status -> publishBatch(connection));
        return sent == null ? 0 : sent;
    }

    private int publishBatch(Connection connection) {
        List<OutboxRow> rows = lockBatch();
        if (rows.isEmpty()) {
            return 0;
        }
        List<Outgoing> outgoing = send(rows);

        long deadline = System.nanoTime() + confirmTimeout.toNanos();
        List<Long> sentIds = new ArrayList<>();
        List<Instant> sentCreatedAt = new ArrayList<>();
        List<Refusal> refusals = new ArrayList<>();
        int unanswered = 0;
        for (Outgoing message : outgoing) {
            Answer answer = waitForAnswer(message, deadline);
            switch (answer.kind()) {
                case CONFIRMED -> {
                    sentIds.add(message.row().id());
                    sentCreatedAt.add(message.row().createdAt());
                }
                case REFUSED -> refusals.add(new Refusal(message.row(), answer.reason()));
                case NONE -> unanswered++;
            }
            endPublishSpan(message.span(), answer);
        }

        Instant now = Instant.now(clock);
        markSent(sentIds, now);
        sentCreatedAt.forEach(createdAt -> publishLag.record(Duration.between(createdAt, now)));
        // A lost connection also makes Spring report "refused" for everything still on its way.
        // That is an outage, not a verdict on these events: leave the rows as they are.
        if (!connection.isOpen()) {
            reportBrokerDown("connection lost while publishing");
        } else {
            refusals.forEach(refusal -> recordRefusal(refusal.row(), refusal.reason()));
            if (unanswered > 0) {
                log.warn("RabbitMQ did not confirm {} event(s) within {}; they will be sent again",
                        unanswered, confirmTimeout);
            }
        }
        return sentIds.size();
    }

    /**
     * The index {@code idx_outbox_pending (status, id)} serves this query: MySQL jumps to the first
     * PENDING row and reads in {@code id} order, so a batch reads about as many rows as it sends. The
     * first index, {@code (status, next_attempt_at, id)}, couldn't give {@code id} order, and MySQL
     * walked the whole table instead (task 6.9: 357,098 rows, 4 s per batch, after a day of load tests).
     *
     * <p>{@code FORCE INDEX}: ledger's {@code idx_outbox_sent (status, sent_at)} also starts with
     * {@code status}, and MySQL rates the two the same, so it may pick that one, read <i>every</i> PENDING
     * row and sort them to keep a batch (all 1,000 of a test backlog, ~50,000 of a real one). Only
     * {@code (status, id)} lets it stop after one batch; the hint makes that the plan on every database.
     */
    private List<OutboxRow> lockBatch() {
        return jdbcTemplate.query(
                """
                SELECT id, event_id, event_type, routing_key, payload, attempts, created_at, trace_context
                FROM outbox_events FORCE INDEX (idx_outbox_pending)
                WHERE status = 'PENDING' AND next_attempt_at <= ?
                ORDER BY id
                LIMIT %d
                FOR UPDATE SKIP LOCKED
                """.formatted(batchSize),
                (resultSet, rowNumber) -> new OutboxRow(
                        resultSet.getLong("id"),
                        resultSet.getString("event_id"),
                        resultSet.getString("event_type"),
                        resultSet.getString("routing_key"),
                        resultSet.getString("payload"),
                        resultSet.getInt("attempts"),
                        resultSet.getTimestamp("created_at").toInstant(),
                        resultSet.getString("trace_context")),
                Timestamp.from(Instant.now(clock)));
    }

    /**
     * Sends everything first and waits for the answers afterwards: waiting after each message would
     * cost one round trip per event. {@code invoke} keeps the whole batch on one channel, and
     * RabbitMQ only keeps the order of messages that share a channel.
     *
     * <p>When a send throws, the channel is unusable: the rest of the batch waits for the next run.
     */
    private List<Outgoing> send(List<OutboxRow> rows) {
        List<Outgoing> outgoing = new ArrayList<>();
        try {
            rabbitTemplate.invoke(operations -> {
                for (OutboxRow row : rows) {
                    CorrelationData correlation = new CorrelationData(row.eventId());
                    Span span = startPublishSpan(row);
                    try {
                        rabbitTemplate.send(
                                BankingTopology.EVENTS_EXCHANGE, row.routingKey(), toMessage(row, span), correlation);
                        outgoing.add(new Outgoing(row, correlation, null, span));
                    } catch (AmqpException exception) {
                        outgoing.add(new Outgoing(row, correlation, exception.getMessage(), span));
                        break;
                    }
                }
                return null;
            });
        } catch (AmqpException exception) {
            // No channel could be opened, or closing it failed. What was sent still gets its answer.
            log.warn("RabbitMQ channel problem while publishing: {}", exception.getMessage());
        }
        return outgoing;
    }

    /** Null for an event written outside any trace (e.g. by a job with tracing off): it goes without one. */
    private Span startPublishSpan(OutboxRow row) {
        if (row.traceContext() == null) {
            return null;
        }
        return propagator.extract(TraceContext.decode(row.traceContext()), Map::get)
                .name("publish " + row.eventType())
                .kind(Span.Kind.PRODUCER)
                .remoteServiceName("rabbitmq")
                .tag("messaging.destination", BankingTopology.EVENTS_EXCHANGE)
                .tag("messaging.routing_key", row.routingKey())
                .tag("event.id", row.eventId())
                .start();
    }

    private static void endPublishSpan(Span span, Answer answer) {
        if (span == null) {
            return;
        }
        span.tag("outbox.answer", answer.kind().name());
        if (answer.kind() == AnswerKind.REFUSED) {
            span.error(new IllegalStateException(String.valueOf(answer.reason())));
        }
        span.end();
    }

    private Message toMessage(OutboxRow row, Span span) {
        MessageBuilder builder = MessageBuilder.withBody(row.payload().getBytes(StandardCharsets.UTF_8));
        if (span != null) {
            // traceparent (W3C): the consumer's span becomes a child of this publish span.
            propagator.inject(span.context(), builder, MessageBuilder::setHeader);
        }
        return builder
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name())
                .setMessageId(row.eventId())
                .setType(row.eventType())
                // Written to disk by RabbitMQ: a restart doesn't lose it.
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
    }

    /** The deadline is for the whole batch, so the rows are never locked much longer than that. */
    private static Answer waitForAnswer(Outgoing message, long deadline) {
        if (message.sendError() != null) {
            return new Answer(AnswerKind.REFUSED, message.sendError());
        }
        try {
            long remaining = Math.max(0, deadline - System.nanoTime());
            CorrelationData.Confirm confirm =
                    message.correlation().getFuture().get(remaining, TimeUnit.NANOSECONDS);
            return confirm.ack()
                    ? new Answer(AnswerKind.CONFIRMED, null)
                    : new Answer(AnswerKind.REFUSED, confirm.reason());
        } catch (TimeoutException exception) {
            return new Answer(AnswerKind.NONE, null);
        } catch (ExecutionException exception) {
            return new Answer(AnswerKind.REFUSED, String.valueOf(exception.getCause()));
        } catch (InterruptedException exception) {
            // The service is stopping. Unanswered rows stay PENDING and go out after the restart.
            Thread.currentThread().interrupt();
            return new Answer(AnswerKind.NONE, null);
        }
    }

    private void markSent(List<Long> ids, Instant sentAt) {
        Timestamp now = Timestamp.from(sentAt);
        jdbcTemplate.batchUpdate(
                "UPDATE outbox_events SET status = 'SENT', sent_at = ? WHERE id = ?",
                ids.stream().map(id -> new Object[] {now, id}).toList());
    }

    private void recordRefusal(OutboxRow row, String reason) {
        int attempts = row.attempts() + 1;
        boolean giveUp = attempts >= MAX_ATTEMPTS;
        jdbcTemplate.update(
                "UPDATE outbox_events SET status = ?, attempts = ?, next_attempt_at = ? WHERE id = ?",
                giveUp ? "FAILED" : "PENDING",
                attempts,
                Timestamp.from(Instant.now(clock).plus(backoff(attempts))),
                row.id());
        if (giveUp) {
            failedCounter.increment();
            log.error("Outbox event {} ({}) FAILED after {} attempts: {}",
                    row.eventId(), row.eventType(), attempts, reason);
        } else {
            log.warn("Outbox event {} ({}) refused, attempt {}: {}",
                    row.eventId(), row.eventType(), attempts, reason);
        }
    }

    /** 2 s, 4 s, 8 s... up to 5 minutes. */
    static Duration backoff(int attempts) {
        Duration delay = Duration.ofSeconds(1L << Math.min(attempts, 20));
        return delay.compareTo(MAX_BACKOFF) < 0 ? delay : MAX_BACKOFF;
    }

    private void reportBrokerDown(String reason) {
        if (!brokerDown) {
            brokerDown = true;
            log.warn("RabbitMQ is unreachable, events wait in the outbox: {}", reason);
        }
    }

    private double countPending() {
        Long pending = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE status = 'PENDING'", Long.class);
        return pending == null ? 0 : pending;
    }

    private record OutboxRow(
            long id, String eventId, String eventType, String routingKey, String payload, int attempts,
            Instant createdAt, String traceContext) {
    }

    /** {@code sendError}: why the send itself threw, or null when the message left. {@code span} may be null. */
    private record Outgoing(OutboxRow row, CorrelationData correlation, String sendError, Span span) {
    }

    private record Refusal(OutboxRow row, String reason) {
    }

    private enum AnswerKind { CONFIRMED, REFUSED, NONE }

    private record Answer(AnswerKind kind, String reason) {
    }
}
