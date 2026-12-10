package com.bank.management.fraud.alert;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.outbox.OutboxService;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the {@code fraud.alert.*} events to the outbox (DESIGN §5.4, §11), always the same way:
 * producer fraud-service, aggregate {@code fraud-alert:<id>}, and the alert's version after the change
 * as the aggregate version.
 *
 * <p>{@code MANDATORY}: in the same transaction as the alert change, so both are saved or neither.
 */
@Component
public class AlertEvents {
    private static final String PRODUCER = "fraud-service";

    private final OutboxService outboxService;

    public AlertEvents(OutboxService outboxService) {
        this.outboxService = outboxService;
    }

    /** Payload of {@code fraud.alert.resolved}: ledger releases or rejects the held transfer. */
    public record Resolved(long alertId, long userId, long accountId, String transferRef, String outcome) {
    }

    /** Payload of {@code fraud.alert.assigned}: notification-service tells the assignee (task 4.13). */
    public record Assigned(long alertId, long assignedTo, String severity, String transferRef) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void raised(long alertId, long version, FraudAlertRaisedEvent payload, Instant now) {
        add(FraudAlertRaisedEvent.TYPE, alertId, version, payload, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void resolved(long alertId, long version, Resolved payload, Instant now) {
        add("fraud.alert.resolved", alertId, version, payload, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assigned(long alertId, long version, Assigned payload, Instant now) {
        add("fraud.alert.assigned", alertId, version, payload, now);
    }

    private void add(String type, long alertId, long version, Object payload, Instant now) {
        outboxService.add(new EventEnvelope<>(
                UUID.randomUUID(), type, 1, now, PRODUCER, "fraud-alert:" + alertId, version, payload));
    }
}
