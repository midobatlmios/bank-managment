package com.bank.management.notification.messaging;

import com.bank.management.common.core.event.EventEnvelope;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * One piece of work done for some event types. {@link NotificationEventListener} calls every handler
 * that wants the event, all inside the same {@link
 * com.bank.management.common.web.messaging.IdempotentConsumer} transaction: either they all take
 * effect, or none does and the event is retried.
 *
 * <p>Several handlers may want the same event: {@code user.registered} fills the user directory
 * (task 4.7) and will also make the welcome notification (task 4.8).
 */
public interface EventHandler {
    /** The routing keys this handler wants (DESIGN §11). The queue is bound to exactly these. */
    Set<String> eventTypes();

    /** Database work only: it runs in the consumer's transaction (DESIGN §5.5). */
    void handle(EventEnvelope<JsonNode> event);
}
