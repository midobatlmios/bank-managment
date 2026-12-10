package com.bank.management.notification.staff;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.notification.directory.UserDirectory;
import com.bank.management.notification.inbox.MoneyText;
import com.bank.management.notification.inbox.NotificationLanguage;
import com.bank.management.notification.inbox.NotificationType;
import com.bank.management.notification.inbox.NotificationWriter;
import com.bank.management.notification.messaging.EventHandler;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Staff notifications (DESIGN §10, task 4.13): work waiting for an employee or an admin.
 *
 * <p><b>Who gets them is decided now</b>, from our {@link UserDirectory}: the staff we know when the
 * event is handled. Each one gets their own notification, in their own language and with their own
 * preferences: {@link NotificationWriter} does exactly what it does for a customer.
 *
 * <p>All of it runs in the consumer's one transaction (§5.5): if writing for the 7th employee fails,
 * none of the 7 is kept, and the retry writes all of them again. Never "half the staff were told".
 *
 * <p>Runs after the other handlers ({@code @Order}). Nothing depends on that today; it just keeps
 * the customer's own notification first when one event makes both.
 */
@Component
@Order(200)
public class StaffNotificationHandler implements EventHandler {
    static final String EMPLOYEE = "EMPLOYEE";
    static final String ADMIN = "ADMIN";

    private final UserDirectory userDirectory;
    private final NotificationWriter writer;

    public StaffNotificationHandler(UserDirectory userDirectory, NotificationWriter writer) {
        this.userDirectory = userDirectory;
        this.writer = writer;
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of("user.registered", "cash.approval-requested", "fraud.alert.assigned", "reconciliation.failed");
    }

    @Override
    public void handle(EventEnvelope<JsonNode> event) {
        JsonNode p = event.payload();
        switch (event.eventType()) {
            case "user.registered" -> kycToReview(p);
            case "cash.approval-requested" -> cashApprovalNeeded(p);
            case "fraud.alert.assigned" -> writer.write(p.get("assignedTo").asLong(),
                    NotificationType.FRAUD_ALERT_ASSIGNED,
                    values("severity", text(p, "severity"), "reference", text(p, "transferRef")),
                    "/back-office/alerts/" + p.get("alertId").asLong());
            case "reconciliation.failed" -> {
                Map<String, Object> values = values("mismatchCount", p.get("mismatchCount").asLong());
                String link = "/back-office/reconciliation/" + p.get("runId").asLong();
                for (long admin : userDirectory.recipients(ADMIN)) {
                    writer.write(admin, NotificationType.RECONCILIATION_FAILED, values, link);
                }
            }
            default -> throw new IllegalArgumentException("No staff notification for event type " + event.eventType());
        }
    }

    /** Only a new customer has documents to check: a new employee (created by an admin) does not. */
    private void kycToReview(JsonNode p) {
        if (!"CUSTOMER".equals(text(p, "role"))) {
            return;
        }
        long customerId = p.get("userId").asLong();
        Map<String, Object> values = values("firstName", text(p, "firstName"));
        String link = "/back-office/customers/" + customerId;
        for (long employee : userDirectory.recipients(EMPLOYEE)) {
            writer.write(employee, NotificationType.KYC_TO_REVIEW, values, link);
        }
    }

    /** Four-eyes rule: the employee who entered it can't approve it, so telling them would be noise. */
    private void cashApprovalNeeded(JsonNode p) {
        long requestedBy = p.get("requestedBy").asLong();
        BigDecimal amount = p.get("amount").decimalValue();
        String currency = text(p, "currency");
        String reference = text(p, "operationRef");
        Function<NotificationLanguage, Map<String, ?>> values = language -> values(
                "type", text(p, "type"),
                "reference", reference,
                "amount", MoneyText.format(amount, currency, language));
        String link = "/back-office/cash/" + reference;
        List<Long> employees = userDirectory.recipients(EMPLOYEE);
        for (long employee : employees) {
            if (employee != requestedBy) {
                writer.write(employee, NotificationType.CASH_APPROVAL_NEEDED, values, link);
            }
        }
    }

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
