package com.bank.management.fraud.alert;

import com.bank.management.common.core.error.ConflictException;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.page.PageResponse;
import com.bank.management.fraud.alert.AlertViews.CustomerView;
import com.bank.management.fraud.alert.AlertViews.Outcome;
import com.bank.management.fraud.alert.AlertViews.StaffView;
import com.bank.management.fraud.rule.RiskAssessment.Severity;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The alert workflow (DESIGN §9, "Rules of the workflow").
 *
 * <ul>
 *   <li><b>Assign</b> (ADMIN): OPEN or INVESTIGATING → INVESTIGATING with that employee;
 *       {@code fraud.alert.assigned} tells them.</li>
 *   <li><b>Resolve</b> (EMPLOYEE, ADMIN): → CONFIRMED_FRAUD or FALSE_POSITIVE, with notes;
 *       {@code fraud.alert.resolved} lets the ledger release or reject the held transfer and release
 *       the freeze.</li>
 *   <li><b>Customer response</b> (the alert's own customer, once): DENIED raises the alert to
 *       CRITICAL and, if it wasn't already, publishes {@code fraud.alert.raised}, so the ledger
 *       freezes the account.</li>
 * </ul>
 *
 * <p>A resolved alert is final: nothing changes it any more (409). Every change locks the row first
 * ({@link AlertRepository#lock}) and is saved with its event in one transaction.
 */
@Service
public class AlertService {
    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    private final AlertRepository alerts;
    private final AlertEvents events;
    private final Clock clock;

    public AlertService(AlertRepository alerts, AlertEvents events, Clock clock) {
        this.alerts = alerts;
        this.events = events;
        this.clock = clock;
    }

    public PageResponse<StaffView> search(AlertStatus status, Severity severity, int page, int size) {
        return PageResponse.from(alerts.search(status, severity, PageRequest.of(page, size)), StaffView::of);
    }

    public StaffView get(long id) {
        return StaffView.of(alerts.find(id).orElseThrow(() -> notFound(id)));
    }

    public PageResponse<CustomerView> mine(long userId, int page, int size) {
        return PageResponse.from(alerts.forUser(userId, PageRequest.of(page, size)), CustomerView::of);
    }

    @Transactional
    public StaffView assign(long id, long assigneeId, long adminId) {
        FraudAlert alert = alerts.lock(id).orElseThrow(() -> notFound(id));
        requireOpen(alert);
        Instant now = clock.instant();

        alerts.assign(id, assigneeId, now);
        events.assigned(id, alert.version() + 1,
                new AlertEvents.Assigned(id, assigneeId, alert.severity().name(), alert.transferReference()), now);
        log.info("Fraud alert {} assigned to {} by {}", id, assigneeId, adminId);
        return get(id);
    }

    @Transactional
    public StaffView resolve(long id, Outcome outcome, String notes, long staffId) {
        FraudAlert alert = alerts.lock(id).orElseThrow(() -> notFound(id));
        requireOpen(alert);
        Instant now = clock.instant();

        alerts.resolve(id, outcome.status(), notes.strip(), staffId, now);
        events.resolved(id, alert.version() + 1, new AlertEvents.Resolved(
                id, alert.userId(), alert.accountId(), alert.transferReference(), outcome.name()), now);
        log.info("Fraud alert {} resolved as {} by {}", id, outcome, staffId);
        return get(id);
    }

    /**
     * "Was this you?" Only the alert's own customer may answer, and only once.
     *
     * <p>Someone else's alert answers 404, the same as an alert that doesn't exist: a 403 would tell
     * them that alert id is real.
     */
    @Transactional
    public CustomerView respond(long id, long userId, CustomerResponse response) {
        FraudAlert alert = alerts.lock(id).filter(found -> found.userId() == userId)
                .orElseThrow(() -> notFound(id));
        if (alert.customerResponse() != null) {
            throw new ConflictException("This alert was already answered");
        }
        requireOpen(alert);
        Instant now = clock.instant();

        boolean denied = response == CustomerResponse.DENIED_BY_CUSTOMER;
        Severity severity = denied ? Severity.CRITICAL : alert.severity();
        alerts.recordCustomerResponse(id, response, severity, now);
        if (denied && alert.severity() != Severity.CRITICAL) {
            // Not already CRITICAL, so no freeze was asked for yet: ask for it now. An alert that was
            // CRITICAL from the start already sent this event at the pre-check.
            events.raised(id, alert.version() + 1, new FraudAlertRaisedEvent(
                    id, alert.userId(), alert.accountId(), alert.transferReference(), Severity.CRITICAL.name()), now);
        }
        log.info("Customer {} answered fraud alert {}: {}", userId, id, response);
        return CustomerView.of(alerts.find(id).orElseThrow());
    }

    private static void requireOpen(FraudAlert alert) {
        if (alert.status().isResolved()) {
            throw new ConflictException("This alert is already resolved (" + alert.status() + ")");
        }
    }

    private static NotFoundException notFound(long id) {
        return new NotFoundException("Fraud alert " + id + " not found");
    }
}
