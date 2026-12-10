package com.bank.management.fraud.alert;

/**
 * Payload of {@code fraud.alert.raised} (DESIGN §11). The ledger freezes the account (FRAUD freeze
 * linked to {@code alertId}); notification-service warns the customer.
 *
 * @param alertId the alert's numeric id, as in {@code /api/fraud/alerts/{id}}
 */
public record FraudAlertRaisedEvent(long alertId, long userId, long accountId, String transferRef, String severity) {
    public static final String TYPE = "fraud.alert.raised";
}
