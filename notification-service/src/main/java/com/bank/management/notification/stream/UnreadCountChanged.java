package com.bank.management.notification.stream;

/**
 * "This user's unread count may have changed": a new in-app notification, or one read. Published
 * inside the transaction, and handled only <b>after it commits</b> ({@link UnreadCountPusher}).
 */
public record UnreadCountChanged(long userId) {
}
