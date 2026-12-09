package com.bank.management.notification.stream;

import com.bank.management.notification.inbox.NotificationRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Pushes the new unread count to the user's open streams (task 4.12).
 *
 * <p><b>After commit</b>, never before: before the commit, the new notification can still be rolled
 * back (a second copy of the same event loses the race in {@code IdempotentConsumer}, or a later
 * handler fails). Pushing then would show the user a count that never really happened. After the
 * commit, a new query sees exactly what the inbox will show.
 *
 * <p>The count is read again, not "+1": two events at the same moment would otherwise each send a
 * count that misses the other one.
 */
@Component
public class UnreadCountPusher {
    private final NotificationStreams streams;
    private final NotificationRepository notifications;

    public UnreadCountPusher(NotificationStreams streams, NotificationRepository notifications) {
        this.streams = streams;
        this.notifications = notifications;
    }

    /**
     * {@code fallbackExecution}: when there is no transaction at all (a repository call on its own
     * already committed), push right away instead of dropping the change.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onUnreadCountChanged(UnreadCountChanged change) {
        // Most users have no page open: then there is nothing to send, and no query to run.
        if (!streams.hasStreams(change.userId())) {
            return;
        }
        streams.pushUnreadCount(
                change.userId(), notifications.countByUserIdAndInAppTrueAndReadAtIsNull(change.userId()));
    }
}
