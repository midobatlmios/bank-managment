package com.bank.management.common.web.outbox;

import com.bank.management.common.core.event.EventEnvelope;
import java.time.Clock;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Transactional outbox writer (DESIGN §5.4), shared by every service that produces events.
 *
 * <p>Why in common-web: ledger-service and auth-service (and later fraud-service) all write
 * events the same way, into their own {@code outbox_events} table. One copy of the code means
 * one set of rules ("must run inside the business transaction", "aggregateId is type:id").
 *
 * <p>{@code MANDATORY}: the event row must be saved in the <i>same</i> transaction as the business
 * change, so both are committed or both are rolled back. Called without a transaction, it fails.
 */
@Service
public class OutboxService {
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /** Same optional Clock as {@code AuditService}: the service's Clock bean if it has one, else UTC. */
    public OutboxService(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, ObjectProvider<Clock> clock) {
        this.clock = clock.getIfAvailable(Clock::systemUTC);
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(EventEnvelope<?> event) {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(event.eventId(), "event.eventId");
        String eventType = requireText(event.eventType(), "event.eventType", 100);
        String aggregateId = requireText(event.aggregateId(), "event.aggregateId", 201);

        int separator = aggregateId.indexOf(':');
        if (separator <= 0 || separator == aggregateId.length() - 1) {
            throw new IllegalArgumentException("event.aggregateId must have the form '<type>:<id>'");
        }
        String aggregateType = requireText(
                aggregateId.substring(0, separator), "aggregateType", 100);
        String aggregateIdentifier = requireText(
                aggregateId.substring(separator + 1), "aggregateId", 100);
        String payload = objectMapper.writeValueAsString(event);
        Instant now = Instant.now(clock);

        jdbcTemplate.update(
                """
                INSERT INTO outbox_events (
                    event_id, aggregate_type, aggregate_id, aggregate_version, event_type, routing_key,
                    payload, status, attempts, next_attempt_at, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, ?, ?)
                """,
                event.eventId().toString(),
                aggregateType,
                aggregateIdentifier,
                event.aggregateVersion(),
                eventType,
                eventType,
                payload,
                Timestamp.from(now),
                Timestamp.from(now));
    }

    private String requireText(String value, String field, int maxLength) {
        Objects.requireNonNull(value, field);
        if (value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException(
                    field + " must be non-blank and at most " + maxLength + " characters");
        }
        return value;
    }
}
