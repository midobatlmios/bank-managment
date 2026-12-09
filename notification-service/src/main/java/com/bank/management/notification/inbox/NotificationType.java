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
    PASSWORD_CHANGED,
    ACCOUNT_OPENED,
    ACCOUNT_FROZEN,
    ACCOUNT_UNFROZEN,
    ACCOUNT_CLOSED,
    CASH_COMPLETED,
    TRANSFER_SENT,
    TRANSFER_RECEIVED,
    TRANSFER_HELD,
    TRANSFER_REJECTED,
    TRANSFER_FAILED,
    FRAUD_ALERT,
    FRAUD_ALERT_RESOLVED
}
