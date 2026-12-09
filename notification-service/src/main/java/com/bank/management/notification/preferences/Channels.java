package com.bank.management.notification.preferences;

/** Where a type of notification goes: the in-app inbox, email, both, or nowhere. */
public record Channels(boolean inApp, boolean email) {
    /** What a user gets until they change something: both channels. */
    public static final Channels BOTH = new Channels(true, true);

    public boolean none() {
        return !inApp && !email;
    }
}
