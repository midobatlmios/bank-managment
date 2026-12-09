package com.bank.management.notification.inbox;

import java.util.Locale;

/** The two languages of the bank (DESIGN §7: a user's {@code language} is FR or EN). */
public enum NotificationLanguage {
    FR(Locale.FRANCE),
    EN(Locale.UK);

    /** For a user we don't know yet: French, the bank's first language (DESIGN §10). */
    public static final NotificationLanguage DEFAULT = FR;

    private final Locale locale;

    NotificationLanguage(Locale locale) {
        this.locale = locale;
    }

    public Locale locale() {
        return locale;
    }

    /** {@code null} or anything unknown gives {@link #DEFAULT}: a missing language is no reason to lose a notification. */
    public static NotificationLanguage of(String code) {
        if (code != null) {
            for (NotificationLanguage language : values()) {
                if (language.name().equals(code)) {
                    return language;
                }
            }
        }
        return DEFAULT;
    }
}
