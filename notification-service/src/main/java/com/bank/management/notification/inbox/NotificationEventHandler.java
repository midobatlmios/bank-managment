package com.bank.management.notification.inbox;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.notification.messaging.EventHandler;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Turns each customer event of the catalogue into notifications (DESIGN §10, §11; task 4.8).
 *
 * <p><b>Runs after the user directory</b> ({@code @Order}): for {@code user.registered} and
 * {@code user.updated}, the directory stores the language first, so the welcome message is already
 * in the language the user just chose.
 *
 * <p>We read only the payload fields we need, by name. A field another service adds later is simply
 * ignored, so producers can grow their events without breaking us.
 *
 * <p>Not here: the staff notifications ({@code StaffNotificationHandler}, task 4.13). The
 * preferences that may turn a channel off are applied by {@link NotificationWriter}.
 */
@Component
@Order(100)
public class NotificationEventHandler implements EventHandler {
    private static final String PROFILE_LINK = "/profile";

    private final NotificationWriter writer;

    public NotificationEventHandler(NotificationWriter writer) {
        this.writer = writer;
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of(
                "user.registered", "user.updated", "user.status-changed", "user.kyc-changed",
                "user.password-changed",
                "account.opened", "account.frozen", "account.unfrozen", "account.closed",
                "cash.completed",
                "transfer.completed", "transfer.held", "transfer.rejected", "transfer.failed",
                "fraud.alert.raised", "fraud.alert.resolved");
    }

    @Override
    public void handle(EventEnvelope<JsonNode> event) {
        JsonNode p = event.payload();
        long userId = p.get("userId").asLong();
        switch (event.eventType()) {
            case "user.registered" -> writer.write(userId, NotificationType.WELCOME,
                    values("firstName", text(p, "firstName"), "role", text(p, "role")), PROFILE_LINK);
            case "user.updated" -> writer.write(userId, NotificationType.PROFILE_UPDATED, Map.of(), PROFILE_LINK);
            case "user.status-changed" -> writer.write(userId, NotificationType.USER_STATUS_CHANGED,
                    values("newStatus", text(p, "newStatus")), PROFILE_LINK);
            case "user.kyc-changed" -> writer.write(userId, NotificationType.KYC_UPDATED,
                    values("kycStatus", text(p, "kycStatus"), "note", text(p, "note")), PROFILE_LINK);
            case "user.password-changed" ->
                    writer.write(userId, NotificationType.PASSWORD_CHANGED, Map.of(), PROFILE_LINK);

            case "account.opened" -> writer.write(userId, NotificationType.ACCOUNT_OPENED,
                    values("accountNumber", text(p, "accountNumber"), "productCode", text(p, "productCode")),
                    accountLink(p, "accountId"));
            case "account.frozen" -> writer.write(userId, NotificationType.ACCOUNT_FROZEN,
                    values("freezeType", text(p, "freezeType")), accountLink(p, "accountId"));
            case "account.unfrozen" ->
                    writer.write(userId, NotificationType.ACCOUNT_UNFROZEN, Map.of(), accountLink(p, "accountId"));
            case "account.closed" ->
                    writer.write(userId, NotificationType.ACCOUNT_CLOSED, Map.of(), accountLink(p, "accountId"));

            case "cash.completed" -> writer.write(userId, NotificationType.CASH_COMPLETED,
                    withAmount(p, values("type", text(p, "type"), "reference", text(p, "operationRef"))),
                    accountLink(p, "accountId"));

            case "transfer.completed" -> transferCompleted(userId, p);
            case "transfer.held" -> writer.write(userId, NotificationType.TRANSFER_HELD,
                    values("reference", text(p, "transferRef"), "holdReason", text(p, "holdReason")),
                    transferLink(p));
            case "transfer.rejected" -> writer.write(userId, NotificationType.TRANSFER_REJECTED,
                    withAmount(p, values("reference", text(p, "transferRef"))), transferLink(p));
            case "transfer.failed" -> writer.write(userId, NotificationType.TRANSFER_FAILED,
                    withAmount(p, values("reference", text(p, "transferRef"), "code", text(p, "code"))),
                    transferLink(p));

            case "fraud.alert.raised" -> writer.write(userId, NotificationType.FRAUD_ALERT,
                    values("reference", text(p, "transferRef")), alertLink(p));
            case "fraud.alert.resolved" -> writer.write(userId, NotificationType.FRAUD_ALERT_RESOLVED,
                    values("outcome", text(p, "outcome"), "reference", text(p, "transferRef")), alertLink(p));

            default -> throw new IllegalArgumentException("No notification for event type " + event.eventType());
        }
    }

    /** Both sides are told; a transfer between one person's own accounts makes only one notification. */
    private void transferCompleted(long userId, JsonNode p) {
        writer.write(userId, NotificationType.TRANSFER_SENT,
                withAmount(p, values("reference", text(p, "transferRef"))), transferLink(p));
        long toUserId = p.get("toUserId").asLong();
        if (toUserId != userId) {
            writer.write(toUserId, NotificationType.TRANSFER_RECEIVED,
                    withAmount(p, values()), accountLink(p, "toAccountId"));
        }
    }

    /** Adds {@code amount}, written for the reader's language, to the other values. */
    private static Function<NotificationLanguage, Map<String, ?>> withAmount(JsonNode p, Map<String, Object> values) {
        BigDecimal amount = p.get("amount").decimalValue();
        String currency = text(p, "currency");
        return language -> {
            Map<String, Object> all = new HashMap<>(values);
            all.put("amount", MoneyText.format(amount, currency, language));
            return all;
        };
    }

    private static String accountLink(JsonNode p, String field) {
        return "/accounts/" + p.get(field).asLong();
    }

    /** By reference: the event has no transfer id, and the page looks it up (task 7B.12). */
    private static String transferLink(JsonNode p) {
        return "/transfers/ref/" + text(p, "transferRef");
    }

    private static String alertLink(JsonNode p) {
        return "/alerts/" + p.get("alertId").asLong();
    }

    /** A text field, or {@code null} if it is missing or null (a KYC approval has no note). */
    private static String text(JsonNode p, String field) {
        JsonNode value = p.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    /** Like {@code Map.of}, but a value may be null. */
    private static Map<String, Object> values(Object... namesAndValues) {
        Map<String, Object> values = new HashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            values.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return values;
    }
}
