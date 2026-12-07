package com.bank.management.auth.staff;

import com.bank.management.common.web.page.PageResponse;
import com.bank.management.common.web.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Staff endpoints on users (DESIGN §7). The roles are enforced in SecurityConfiguration:
 * <ul>
 *   <li>EMPLOYEE, ADMIN: view, search, KYC decision;</li>
 *   <li>ADMIN only: role, lock, unlock, create staff.</li>
 * </ul>
 */
@RestController
public class UserAdminController {
    private final UserAdminService userAdminService;

    public UserAdminController(UserAdminService userAdminService) {
        this.userAdminService = userAdminService;
    }

    @GetMapping("/api/users/{id}")
    public StaffUserView view(@PathVariable @Positive long id) {
        return userAdminService.view(id);
    }

    /** A POST, not a GET, so the filters can grow without a long query string (like the ledger's search). */
    @PostMapping("/api/users/search")
    public PageResponse<UserSearchResult> search(@Valid @RequestBody UserSearchRequest request) {
        return userAdminService.search(request);
    }

    @PutMapping("/api/users/{id}/kyc")
    public StaffUserView decideKyc(
            @AuthenticationPrincipal CurrentUser actor,
            @PathVariable @Positive long id,
            @Valid @RequestBody KycDecisionRequest request) {
        return userAdminService.decideKyc(actor.userId(), id, request);
    }

    @PutMapping("/api/users/{id}/role")
    public StaffUserView changeRole(
            @AuthenticationPrincipal CurrentUser actor,
            @PathVariable @Positive long id,
            @Valid @RequestBody RoleChangeRequest request) {
        return userAdminService.changeRole(actor.userId(), id, request.role());
    }

    @PutMapping("/api/users/{id}/lock")
    public StaffUserView lock(@AuthenticationPrincipal CurrentUser actor, @PathVariable @Positive long id) {
        return userAdminService.lock(actor.userId(), id);
    }

    @PutMapping("/api/users/{id}/unlock")
    public StaffUserView unlock(@AuthenticationPrincipal CurrentUser actor, @PathVariable @Positive long id) {
        return userAdminService.unlock(actor.userId(), id);
    }

    @PostMapping("/api/staff")
    @ResponseStatus(HttpStatus.CREATED)
    public CreateStaffResponse createStaff(@Valid @RequestBody CreateStaffRequest request) {
        return userAdminService.createStaff(request);
    }
}
