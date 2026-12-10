package com.bank.management.fraud.alert;

import com.bank.management.fraud.rule.RiskAssessment.Decision;
import com.bank.management.fraud.rule.RiskAssessment.Severity;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** What the alerts API sends and receives (DESIGN §9, Endpoints). */
public final class AlertViews {
    private AlertViews() {
    }

    /** Everything about an alert, for staff. */
    public record StaffView(
            long id,
            String reference,
            long userId,
            long accountId,
            String transferReference,
            List<String> triggeredRules,
            int riskScore,
            Severity severity,
            Decision decision,
            AlertStatus status,
            CustomerResponse customerResponse,
            Long assignedTo,
            String resolutionNotes,
            Instant resolvedAt,
            Long resolvedBy,
            Instant createdAt,
            Instant updatedAt) {

        static StaffView of(FraudAlert alert) {
            return new StaffView(alert.id(), alert.reference(), alert.userId(), alert.accountId(),
                    alert.transferReference(), alert.triggeredRules(), alert.riskScore(), alert.severity(),
                    alert.decision(), alert.status(), alert.customerResponse(), alert.assignedTo(),
                    alert.resolutionNotes(), alert.resolvedAt(), alert.resolvedBy(), alert.createdAt(),
                    alert.updatedAt());
        }
    }

    /**
     * What a customer sees about their own alert: enough to recognise the transfer and answer "Was
     * this you?". <b>Not</b> the score or the rules that fired: a fraudster using a stolen account
     * would learn exactly what to avoid next time. Not the staff's notes or names either.
     *
     * @param id used in the answer's URL, {@code /api/fraud/alerts/{id}/customer-response}
     */
    public record CustomerView(
            long id,
            String transferReference,
            Severity severity,
            AlertStatus status,
            CustomerResponse customerResponse,
            Instant createdAt,
            Instant resolvedAt) {

        static CustomerView of(FraudAlert alert) {
            return new CustomerView(alert.id(), alert.transferReference(), alert.severity(), alert.status(),
                    alert.customerResponse(), alert.createdAt(), alert.resolvedAt());
        }
    }

    /** {@code PUT /{id}/assign}: the employee (auth user id) who takes the alert. */
    public record AssignRequest(@NotNull @Positive Long assigneeId) {
    }

    /** The two ways an alert ends. */
    public enum Outcome {
        CONFIRMED_FRAUD,
        FALSE_POSITIVE;

        AlertStatus status() {
            return AlertStatus.valueOf(name());
        }
    }

    /**
     * {@code PUT /{id}/resolve}. Notes are required: the next person to read the alert, or an auditor,
     * must see why it was decided this way.
     */
    public record ResolveRequest(@NotNull Outcome status, @NotBlank @Size(max = 1000) String notes) {
    }

    /** {@code PUT /{id}/customer-response}. */
    public record CustomerResponseRequest(@NotNull CustomerResponse response) {
    }
}
