package com.bank.management.notification.inbox;

import java.time.Instant;

/** One notification as the inbox shows it. {@code readAt} is null while it is unread. */
public record NotificationView(
        long id,
        NotificationType type,
        String title,
        String message,
        String link,
        Instant readAt,
        Instant createdAt) {
    static NotificationView from(Notification notification) {
        return new NotificationView(
                notification.getId(),
                notification.getType(),
                notification.getTitle(),
                notification.getMessage(),
                notification.getLink(),
                notification.getReadAt(),
                notification.getCreatedAt());
    }
}
