package com.bank.management.notification.broadcast;

import com.bank.management.notification.directory.UserDirectory;
import com.bank.management.notification.inbox.NotificationType;
import com.bank.management.notification.inbox.NotificationWriter;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * An admin's message to everyone, or to one role (DESIGN §10, task 4.13).
 *
 * <p>The users come from our {@link UserDirectory}, so a user auth-service knows but whose
 * {@code user.registered} we haven't handled yet is not reached. {@link NotificationWriter} does
 * the rest, exactly as for an event: preferences, email, live unread count.
 *
 * <p><b>One transaction for all of them</b>: either everyone gets it or nobody does, and the admin
 * can simply send it again. The cost: with many users it is one long transaction. Fine for a few
 * thousand users; a real bank would write them in batches, in the background.
 */
@Service
public class BroadcastService {
    private static final Logger log = LoggerFactory.getLogger(BroadcastService.class);

    private final UserDirectory userDirectory;
    private final NotificationWriter writer;

    public BroadcastService(UserDirectory userDirectory, NotificationWriter writer) {
        this.userDirectory = userDirectory;
        this.writer = writer;
    }

    @Transactional
    public BroadcastResponse broadcast(long adminId, BroadcastRequest request) {
        String role = request.role() == null ? null : request.role().name();
        Map<String, Object> values = Map.of("title", request.title().strip(), "message", request.message().strip());
        List<Long> users = userDirectory.recipients(role);
        int written = 0;
        for (long userId : users) {
            if (writer.write(userId, NotificationType.BROADCAST, values, request.link()).isPresent()) {
                written++;
            }
        }
        // No audit_log in this service (§5): the log line says who sent what to whom.
        log.info("Broadcast by admin {} to {}: {} notification(s) for {} user(s)",
                adminId, role == null ? "everyone" : role, written, users.size());
        return new BroadcastResponse(written);
    }
}
