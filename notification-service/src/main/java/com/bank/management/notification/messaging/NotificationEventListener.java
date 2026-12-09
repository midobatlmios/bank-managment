package com.bank.management.notification.messaging;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.messaging.IdempotentConsumer;
import com.bank.management.notification.config.NotificationMessagingConfiguration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Reads the {@code notification.events} queue and gives each event to the handlers that want it.
 *
 * <p>One listener for the whole queue, not one per event type: a queue has one order and one
 * {@code .dlq}, and {@link IdempotentConsumer} must wrap <i>all</i> the work for an event in one
 * transaction. A failure in any handler rolls back all of them; after 3 retries the event goes to
 * {@code notification.events.dlq}.
 */
@Component
public class NotificationEventListener {
    private static final Logger log = LoggerFactory.getLogger(NotificationEventListener.class);

    private final IdempotentConsumer idempotentConsumer;
    private final Map<String, List<EventHandler>> handlersByType = new HashMap<>();

    public NotificationEventListener(IdempotentConsumer idempotentConsumer, List<EventHandler> handlers) {
        this.idempotentConsumer = idempotentConsumer;
        for (EventHandler handler : handlers) {
            for (String eventType : handler.eventTypes()) {
                handlersByType.computeIfAbsent(eventType, type -> new ArrayList<>()).add(handler);
            }
        }
    }

    @RabbitListener(queues = NotificationMessagingConfiguration.QUEUE)
    public void receive(Message message) {
        idempotentConsumer.process(NotificationMessagingConfiguration.CONSUMER, message, this::dispatch);
    }

    private void dispatch(EventEnvelope<JsonNode> event) {
        List<EventHandler> handlers = handlersByType.get(event.eventType());
        if (handlers == null) {
            // Only possible if RabbitMQ still has a binding for a type nobody handles any more
            // (removing a handler does not remove its binding). Retrying would not help: skip it.
            log.warn("No handler for event {} ({}); skipped", event.eventId(), event.eventType());
            return;
        }
        for (EventHandler handler : handlers) {
            handler.handle(event);
        }
    }
}
