package com.bank.management.notification.directory;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.notification.messaging.EventHandler;
import java.util.Set;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Feeds {@link UserDirectory} from auth-service's events (DESIGN §10, task 4.7).
 *
 * <p>{@code user.kyc-changed} and {@code user.password-changed} are not here: they change nothing we
 * keep about a user. They only make notifications (task 4.8).
 *
 * <p>{@code @Order(0)}: runs before the notification handler, so a notification for the same event
 * already uses the language this event just stored.
 */
@Component
@Order(0)
public class UserDirectoryEventHandler implements EventHandler {
    static final String REGISTERED = "user.registered";
    static final String UPDATED = "user.updated";
    static final String STATUS_CHANGED = "user.status-changed";

    private final UserDirectory userDirectory;
    private final ObjectMapper objectMapper;

    public UserDirectoryEventHandler(UserDirectory userDirectory, ObjectMapper objectMapper) {
        this.userDirectory = userDirectory;
        this.objectMapper = objectMapper;
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of(REGISTERED, UPDATED, STATUS_CHANGED);
    }

    @Override
    public void handle(EventEnvelope<JsonNode> event) {
        long version = event.aggregateVersion();
        switch (event.eventType()) {
            case REGISTERED, UPDATED ->
                    userDirectory.applyProfile(objectMapper.treeToValue(event.payload(), UserProfileEvent.class), version);
            case STATUS_CHANGED ->
                    userDirectory.applyStatus(
                            objectMapper.treeToValue(event.payload(), UserStatusChangedEvent.class), version);
            default -> throw new IllegalArgumentException("Not a user directory event: " + event.eventType());
        }
    }
}
