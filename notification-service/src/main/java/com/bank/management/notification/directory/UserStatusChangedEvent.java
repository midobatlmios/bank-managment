package com.bank.management.notification.directory;

/** Payload of {@code user.status-changed} (DESIGN §11). */
public record UserStatusChangedEvent(long userId, String oldStatus, String newStatus) {
}
