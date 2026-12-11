package com.bank.management.fraud.admin;

import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.fraud.admin.RuleViews.CreateRuleRequest;
import com.bank.management.fraud.admin.RuleViews.RuleView;
import com.bank.management.fraud.admin.RuleViews.UpdateRuleRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/fraud/rules}, ADMIN only (checked in {@code SecurityConfiguration}). No DELETE: old alerts
 * and checks still name the rule, so it is disabled instead (DESIGN §9).
 */
@RestController
@RequestMapping("/api/fraud/rules")
class RuleController {
    private final RuleService service;

    RuleController(RuleService service) {
        this.service = service;
    }

    /** All rules, disabled ones too. Few rows, so no paging. */
    @GetMapping
    List<RuleView> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    RuleView get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    RuleView create(@AuthenticationPrincipal CurrentUser admin, @Valid @RequestBody CreateRuleRequest request) {
        return service.create(request, admin.userId());
    }

    @PutMapping("/{id}")
    RuleView update(
            @AuthenticationPrincipal CurrentUser admin, @PathVariable long id,
            @Valid @RequestBody UpdateRuleRequest request) {
        return service.update(id, request, admin.userId());
    }

    @PutMapping("/{id}/enable")
    RuleView enable(@AuthenticationPrincipal CurrentUser admin, @PathVariable long id) {
        return service.setEnabled(id, true, admin.userId());
    }

    @PutMapping("/{id}/disable")
    RuleView disable(@AuthenticationPrincipal CurrentUser admin, @PathVariable long id) {
        return service.setEnabled(id, false, admin.userId());
    }
}
