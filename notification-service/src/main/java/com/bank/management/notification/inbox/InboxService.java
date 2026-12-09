package com.bank.management.notification.inbox;

import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.page.PageResponse;
import java.time.Clock;
import java.time.Instant;
import com.bank.management.notification.stream.UnreadCountChanged;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A user's in-app inbox (DESIGN §10, task 4.10). Every method takes the user id from the token.
 *
 * <p><b>404 for someone else's notification</b>, never 403: a 403 would say "this id exists, but
 * it's not yours", which lets anyone count notifications by trying ids. "Not found" tells nothing.
 */
@Service
public class InboxService {
    /** Newest first; {@code id} breaks the tie between two notifications of the same instant. */
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final NotificationRepository repository;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public InboxService(NotificationRepository repository, ApplicationEventPublisher events, Clock clock) {
        this.repository = repository;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<NotificationView> mine(
            long userId, boolean unreadOnly, NotificationType type, int page, int size) {
        return PageResponse.from(
                repository.findInbox(userId, type, unreadOnly, PageRequest.of(page, size, NEWEST_FIRST)),
                NotificationView::from);
    }

    @Transactional(readOnly = true)
    public UnreadCountResponse unreadCount(long userId) {
        return new UnreadCountResponse(repository.countByUserIdAndInAppTrueAndReadAtIsNull(userId));
    }

    @Transactional
    public NotificationView markRead(long userId, long notificationId) {
        Notification notification = repository.findByIdAndUserIdAndInAppTrue(notificationId, userId)
                .orElseThrow(() -> new NotFoundException("Notification not found"));
        // The change is saved at commit: the entity is managed inside this transaction.
        if (notification.getReadAt() == null) {
            notification.markRead(Instant.now(clock));
            // The user's other tabs update their counter too (task 4.12).
            events.publishEvent(new UnreadCountChanged(userId));
        }
        return NotificationView.from(notification);
    }

    @Transactional
    public ReadAllResponse markAllRead(long userId) {
        int updated = repository.markAllRead(userId, Instant.now(clock));
        if (updated > 0) {
            events.publishEvent(new UnreadCountChanged(userId));
        }
        return new ReadAllResponse(updated);
    }
}
