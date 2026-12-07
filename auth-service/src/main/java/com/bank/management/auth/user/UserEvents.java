package com.bank.management.auth.user;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.outbox.OutboxService;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Writes a {@code user.*} event to the outbox (DESIGN §5.4, §11), always the same way: producer
 * auth-service, aggregate {@code user:<id>}, and the user's {@code @Version} as the aggregate
 * version, so consumers can ignore an older update that arrives after a newer one (§5.5).
 *
 * <p>Call it after the change is flushed, so the version is the new one.
 */
@Component
public class UserEvents {
    private final OutboxService outboxService;

    public UserEvents(OutboxService outboxService) {
        this.outboxService = outboxService;
    }

    public void publish(String eventType, User user, Object payload, Instant now) {
        outboxService.add(new EventEnvelope<>(
                UUID.randomUUID(),
                eventType,
                1,
                now,
                "auth-service",
                "user:" + user.getId(),
                user.getVersion(),
                payload));
    }
}
