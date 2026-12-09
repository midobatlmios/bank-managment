package com.bank.management.notification.inbox;

/**
 * What a notification is about (DESIGN §10). Each one has a template in FR and EN
 * ({@code notification-templates/{fr,en}/<NAME>.txt}), and preferences are set per type (task 4.9).
 */
public enum NotificationType {
    WELCOME,
    PROFILE_UPDATED,
    USER_STATUS_CHANGED,
    KYC_UPDATED,
    PASSWORD_CHANGED(true),
    ACCOUNT_OPENED,
    ACCOUNT_FROZEN(true),
    ACCOUNT_UNFROZEN,
    ACCOUNT_CLOSED,
    CASH_COMPLETED,
    TRANSFER_SENT,
    TRANSFER_RECEIVED,
    TRANSFER_HELD,
    TRANSFER_REJECTED,
    TRANSFER_FAILED,
    FRAUD_ALERT(true),
    FRAUD_ALERT_RESOLVED;

    private final boolean security;

    NotificationType() {
        this(false);
    }

    NotificationType(boolean security) {
        this.security = security;
    }

    /**
     * A warning about the user's own security: someone else changed the password, the account was
     * frozen, a payment looks like fraud. At least one channel must stay on (DESIGN §10), or the
     * user could miss exactly the message that tells them something is wrong.
     */
    public boolean isSecurity() {
        return security;
    }
}
