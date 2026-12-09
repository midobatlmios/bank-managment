package com.bank.management.notification.preferences;

import com.bank.management.notification.inbox.NotificationType;

/** One type and its channels. {@code security}: the screen can explain why both can't be off. */
public record PreferenceView(NotificationType type, boolean inApp, boolean email, boolean security) {
}
