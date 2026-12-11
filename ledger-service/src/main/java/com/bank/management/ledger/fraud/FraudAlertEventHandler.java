package com.bank.management.ledger.fraud;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.ledger.account.AccountFreezeService;
import com.bank.management.ledger.transfer.TransferTransactionService;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * What the ledger does with fraud-service's alert events (DESIGN §5.3, §8.5 "Held transfers", §8.9;
 * task 5.8). {@link FraudAlertEventListener} calls it inside the idempotent consumer's transaction,
 * so a redelivered copy of an event is skipped.
 *
 * <ul>
 *   <li>{@code fraud.alert.raised}, CRITICAL: add a FRAUD freeze linked to the alert id (once).
 *   <li>{@code fraud.alert.resolved}, FALSE_POSITIVE: release that freeze, then run the held transfer.
 *       It may still FAIL (the money may be gone by now); then it is saved FAILED with the reason.
 *   <li>{@code fraud.alert.resolved}, CONFIRMED_FRAUD: the held transfer is REJECTED, the freeze stays.
 * </ul>
 */
@Component
public class FraudAlertEventHandler {
    static final String RAISED = "fraud.alert.raised";
    static final String RESOLVED = "fraud.alert.resolved";

    private static final Logger log = LoggerFactory.getLogger(FraudAlertEventHandler.class);

    private final AccountFreezeService freezeService;
    private final TransferTransactionService transfers;
    private final Clock clock;

    public FraudAlertEventHandler(
            AccountFreezeService freezeService,
            TransferTransactionService transfers,
            Clock clock) {
        this.freezeService = freezeService;
        this.transfers = transfers;
        this.clock = clock;
    }

    public void handle(EventEnvelope<JsonNode> event) {
        JsonNode payload = Objects.requireNonNull(event.payload(), "payload");
        switch (event.eventType()) {
            case RAISED -> raised(payload);
            case RESOLVED -> resolved(payload);
            // The queue is bound to these two only, so this is a binding added by hand. Skip it (it is
            // still marked processed): retrying can't make the ledger understand it.
            default -> log.warn("ledger.events got {}, which the ledger doesn't handle; skipped", event.eventType());
        }
    }

    private void raised(JsonNode payload) {
        long alertId = number(payload, "alertId");
        long accountId = number(payload, "accountId");
        String severity = text(payload, "severity");
        if (!"CRITICAL".equals(severity)) {
            // Only CRITICAL freezes (§9). fraud-service sends no other today; if it ever does, no freeze.
            log.info("Fraud alert {} is {}, not CRITICAL; no freeze", alertId, severity);
            return;
        }
        if (freezeService.addFraudFreezeIfMissing(accountId, alertId, Instant.now(clock))) {
            log.info("Account {} frozen for critical fraud alert {}", accountId, alertId);
        } else {
            log.info("Fraud alert {} already has its freeze; nothing to add", alertId);
        }
    }

    private void resolved(JsonNode payload) {
        long alertId = number(payload, "alertId");
        long accountId = number(payload, "accountId");
        String transferRef = text(payload, "transferRef");
        String outcome = text(payload, "outcome");
        switch (outcome) {
            case "FALSE_POSITIVE" -> {
                try {
                    // Its own transaction: on a business failure only this attempt rolls back...
                    transfers.runReleasedHold(transferRef, alertId, accountId);
                } catch (BusinessException failure) {
                    // ...and a new one saves FAILED (§8.5 steps 6 and 7).
                    transfers.failReleasedHold(transferRef, alertId, accountId, failure);
                }
            }
            case "CONFIRMED_FRAUD" -> transfers.rejectHeldTransfer(transferRef, alertId, accountId);
            // A broken event: fail, so it is retried and then parked in ledger.events.dlq for a person.
            default -> throw new IllegalArgumentException("Fraud alert " + alertId + " has unknown outcome " + outcome);
        }
    }

    /** A missing field is a broken event: fail, so it ends in the .dlq instead of half-handled. */
    private static JsonNode required(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        if (node == null || node.isNull()) {
            throw new IllegalArgumentException("Fraud alert event without " + field);
        }
        return node;
    }

    private static String text(JsonNode payload, String field) {
        return required(payload, field).asString();
    }

    private static long number(JsonNode payload, String field) {
        JsonNode node = required(payload, field);
        if (!node.isIntegralNumber()) {
            throw new IllegalArgumentException("Fraud alert event field " + field + " is not a whole number");
        }
        return node.longValue();
    }
}
