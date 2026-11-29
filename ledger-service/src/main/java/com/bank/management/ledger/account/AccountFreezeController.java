package com.bank.management.ledger.account;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Freezes")
@RequestMapping("/api/accounts/{accountId}/freezes")
public class AccountFreezeController {
    private final AccountFreezeService freezeService;

    public AccountFreezeController(AccountFreezeService freezeService) {
        this.freezeService = freezeService;
    }

    @PostMapping
    @PreAuthorize("hasRole('EMPLOYEE')")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Freeze an account: blocks outgoing money (employee)")
    public AccountFreezeResponse create(
            @PathVariable long accountId,
            @Valid @RequestBody CreateFreezeRequest request) {
        return freezeService.createManualFreeze(accountId, request.reason());
    }

    @PostMapping("/{freezeId}/release")
    @PreAuthorize("hasAnyRole('EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Release a freeze (employee: manual ones, admin: any)")
    public AccountFreezeResponse release(
            @PathVariable long accountId,
            @PathVariable long freezeId,
            @Valid @RequestBody ReleaseFreezeRequest request) {
        return freezeService.release(accountId, freezeId, request.note());
    }
}
