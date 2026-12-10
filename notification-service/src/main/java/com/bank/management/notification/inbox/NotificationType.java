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
    FRAUD_ALERT_RESOLVED,

    // Staff only (task 4.13): work waiting for an employee or an admin.
    KYC_TO_REVIEW(false, true),
    CASH_APPROVAL_NEEDED(false, true),
    FRAUD_ALERT_ASSIGNED(false, true),
    RECONCILIATION_FAILED(false, true),

    /** An admin's message to everyone or to one role (task 4.13). */
    BROADCAST;

    private final boolean security;
    private final boolean staffOnly;

    NotificationType() {
        this(false, false);
    }

    NotificationType(boolean security) {
        this(security, false);
    }

    NotificationType(boolean security, boolean staffOnly) {
        this.security = security;
        this.staffOnly = staffOnly;
    }

    /**
     * A warning about the user's own security: someone else changed the password, the account was
     * frozen, a payment looks like fraud. At least one channel must stay on (DESIGN §10), or the
     * user could miss exactly the message that tells them something is wrong.
     */
    public boolean isSecurity() {
        return security;
    }

    /**
     * Only ever sent to EMPLOYEE or ADMIN users. A customer never gets one, so their preferences
     * screen doesn't list it (a "Reconciliation failed" switch would only confuse them).
     */
    public boolean isStaffOnly() {
        return staffOnly;
    }
}
