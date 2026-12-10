package com.bank.management.fraud.alert;

import com.bank.management.common.web.page.PageResponse;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.fraud.alert.AlertViews.AssignRequest;
import com.bank.management.fraud.alert.AlertViews.CustomerResponseRequest;
import com.bank.management.fraud.alert.AlertViews.CustomerView;
import com.bank.management.fraud.alert.AlertViews.ResolveRequest;
import com.bank.management.fraud.alert.AlertViews.StaffView;
import com.bank.management.fraud.rule.RiskAssessment.Severity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/fraud/alerts} (DESIGN §9). Who may call what is checked in {@code SecurityConfiguration},
 * before the body is read. The user always comes from the token, never from the URL or the body.
 */
@RestController
@RequestMapping("/api/fraud/alerts")
class AlertController {
    private final AlertService service;

    AlertController(AlertService service) {
        this.service = service;
    }

    /** EMPLOYEE, ADMIN. Newest first. */
    @GetMapping
    PageResponse<StaffView> search(
            @RequestParam(required = false) AlertStatus status,
            @RequestParam(required = false) Severity severity,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.search(status, severity, page, size);
    }

    /** CUSTOMER: their own alerts. A literal path, so Spring picks it before {@code /{id}}. */
    @GetMapping("/my")
    PageResponse<CustomerView> mine(
            @AuthenticationPrincipal CurrentUser user,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.mine(user.userId(), page, size);
    }

    /** EMPLOYEE, ADMIN. */
    @GetMapping("/{id}")
    StaffView get(@PathVariable long id) {
        return service.get(id);
    }

    /** ADMIN. */
    @PutMapping("/{id}/assign")
    StaffView assign(
            @AuthenticationPrincipal CurrentUser admin, @PathVariable long id, @Valid @RequestBody AssignRequest request) {
        return service.assign(id, request.assigneeId(), admin.userId());
    }

    /** EMPLOYEE, ADMIN. */
    @PutMapping("/{id}/resolve")
    StaffView resolve(
            @AuthenticationPrincipal CurrentUser staff, @PathVariable long id, @Valid @RequestBody ResolveRequest request) {
        return service.resolve(id, request.status(), request.notes(), staff.userId());
    }

    /** CUSTOMER, once. */
    @PutMapping("/{id}/customer-response")
    CustomerView respond(
            @AuthenticationPrincipal CurrentUser customer,
            @PathVariable long id,
            @Valid @RequestBody CustomerResponseRequest request) {
        return service.respond(id, customer.userId(), request.response());
    }
}
