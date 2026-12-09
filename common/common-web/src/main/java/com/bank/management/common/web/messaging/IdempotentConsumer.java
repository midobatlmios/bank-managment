package com.bank.management.common.web.messaging;

import com.bank.management.common.core.event.EventEnvelope;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

/**
 * Handles each event <b>once</b>, even though RabbitMQ may deliver it twice (DESIGN §5.5).
 *
 * <p>Why an event can arrive twice: delivery is "at least once". The outbox publisher may send an
 * event again if RabbitMQ's confirm got lost, and RabbitMQ gives a message again if the consumer
 * died before saying "done". So every consumer must recognise an event it has already handled.
 *
 * <p>How, in <b>one</b> database transaction:
 * <ol>
 *   <li>look for {@code (consumer, event_id)} in {@code processed_events}; found → skip;</li>
 *   <li>run the handler (its database changes join this transaction);</li>
 *   <li>insert the {@code processed_events} row.</li>
 * </ol>
 * One transaction means "the effect" and "I did it" are saved together or not at all. If the
 * handler fails, both roll back, so the retry starts clean. If the row were saved alone, a failed
 * event would be marked done and lost; if the effect were saved alone, a retry would do it twice.
 *
 * <p><b>Two copies at the same moment</b> (two instances, or a redelivery while the first is still
 * running): both may pass step 1. The primary key {@code (consumer, event_id)} lets only one insert
 * in step 3; the other waits for it, gets a duplicate key, and its whole transaction (its effect
 * too) rolls back. We treat that as "already handled", not as an error.
 *
 * <p><b>Only database work</b> in the handler: an email sent from it can't be rolled back. That is
 * why notification-service writes an {@code email_deliveries} row and sends it from a job.
 *
 * <p>Failures are not handled here: the exception goes back to the listener container, which
 * retries 3 times and then sends the message to the queue's {@code .dlq}
 * ({@link EventConsumerConfiguration}).
 */
public class IdempotentConsumer {
    private static final Logger log = LoggerFactory.getLogger(IdempotentConsumer.class);
    private static final TypeReference<EventEnvelope<JsonNode>> ENVELOPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final ObjectReader envelopeReader;
    private final Clock clock;

    public IdempotentConsumer(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            ObjectMapper objectMapper,
            Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        // Money arrives as JSON numbers (300.10). Read as a double, it becomes 300.1, and a big amount
        // loses digits. As BigDecimal it stays exact, the same reason the outbox keeps text (§5.4).
        this.envelopeReader = objectMapper.readerFor(ENVELOPE)
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        this.clock = clock;
    }

    /**
     * Reads the envelope from a RabbitMQ message and handles it once.
     *
     * <p>The payload stays a {@link JsonNode}: each handler turns it into its own record, so this
     * class needs to know no event type.
     *
     * @param consumer who is handling it, for example {@code notification-service}. Two services
     *                 sharing one schema would still each handle the event once.
     * @return {@code true} if the handler ran, {@code false} if the event was already handled
     */
    public boolean process(String consumer, Message message, Consumer<EventEnvelope<JsonNode>> handler) {
        Objects.requireNonNull(message, "message");
        EventEnvelope<JsonNode> event = envelopeReader.readValue(message.getBody());
        return process(consumer, event, handler);
    }

    /** Same, for an envelope already read. */
    public <T> boolean process(String consumer, EventEnvelope<T> event, Consumer<EventEnvelope<T>> handler) {
        Objects.requireNonNull(consumer, "consumer");
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(event.eventId(), "event.eventId");
        Objects.requireNonNull(handler, "handler");
        String eventId = event.eventId().toString();

        try {
            Boolean handled = transactionTemplate.execute(status -> {
                if (alreadyProcessed(consumer, eventId)) {
                    return false;
                }
                handler.accept(event);
                markProcessed(consumer, eventId);
                return true;
            });
            if (Boolean.FALSE.equals(handled)) {
                log.info("{} already handled event {} ({}); skipped", consumer, eventId, event.eventType());
            }
            return Boolean.TRUE.equals(handled);
        } catch (HandledByAnotherDelivery exception) {
            log.info("{} handled event {} ({}) in another delivery at the same time; this copy rolled back",
                    consumer, eventId, event.eventType());
            return false;
        }
    }

    private boolean alreadyProcessed(String consumer, String eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM processed_events WHERE consumer = ? AND event_id = ?",
                Integer.class, consumer, eventId);
        return count != null && count > 0;
    }

    private void markProcessed(String consumer, String eventId) {
        try {
            jdbcTemplate.update(
                    "INSERT INTO processed_events (consumer, event_id, processed_at) VALUES (?, ?, ?)",
                    consumer, eventId, Timestamp.from(Instant.now(clock)));
        } catch (DuplicateKeyException exception) {
            // Only this insert's duplicate means "someone else did it". A duplicate key thrown by the
            // handler itself is a real failure and must be retried, so it is not caught here.
            throw new HandledByAnotherDelivery();
        }
    }

    /** Thrown inside the transaction so it rolls back (the handler's effect with it). */
    private static final class HandledByAnotherDelivery extends RuntimeException {
        HandledByAnotherDelivery() {
            super(null, null, false, false);
        }
    }
}
