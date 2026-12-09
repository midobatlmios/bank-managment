package com.bank.management.notification.preferences;

import com.bank.management.notification.inbox.NotificationType;
import jakarta.validation.constraints.NotNull;

/**
 * One line of {@code PUT /api/notifications/preferences}. {@code Boolean}, not {@code boolean}: a
 * missing field must be a 400, not silently "false" (which could turn a channel off by accident).
 */
public record PreferenceItem(@NotNull NotificationType type, @NotNull Boolean inApp, @NotNull Boolean email) {
}
