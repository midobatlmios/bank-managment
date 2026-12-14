package com.bank.management.ledger.statement;

import com.bank.management.ledger.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Task 7B.6. Owner or staff; the service checks which (others get 404, like the statement). */
@RestController
@Tag(name = "Statements")
@RequestMapping("/api/accounts/{accountId}/balance-history")
public class BalanceHistoryController {
    private final BalanceHistoryService balanceHistoryService;
    private final CurrentUserProvider currentUserProvider;

    public BalanceHistoryController(
            BalanceHistoryService balanceHistoryService, CurrentUserProvider currentUserProvider) {
        this.balanceHistoryService = balanceHistoryService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('CUSTOMER', 'EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Balance at the end of each bank day, oldest first (owner or staff)")
    public BalanceHistory history(
            @PathVariable long accountId,
            @RequestParam(defaultValue = "" + BalanceHistoryService.DEFAULT_DAYS)
                    @Min(1) @Max(BalanceHistoryService.MAX_DAYS) int days) {
        return balanceHistoryService.history(accountId, currentUserProvider.getCurrentUser(), days);
    }
}
