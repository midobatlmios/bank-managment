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

/** Task 7B.7. Owner or staff; the service checks which (others get 404, like the statement). */
@RestController
@Tag(name = "Statements")
@RequestMapping("/api/accounts/{accountId}/monthly-summary")
public class MonthlySummaryController {
    private final MonthlySummaryService monthlySummaryService;
    private final CurrentUserProvider currentUserProvider;

    public MonthlySummaryController(
            MonthlySummaryService monthlySummaryService, CurrentUserProvider currentUserProvider) {
        this.monthlySummaryService = monthlySummaryService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('CUSTOMER', 'EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Money in and out per calendar month, oldest first (owner or staff)")
    public MonthlySummary summary(
            @PathVariable long accountId,
            @RequestParam(defaultValue = "" + MonthlySummaryService.DEFAULT_MONTHS)
                    @Min(1) @Max(MonthlySummaryService.MAX_MONTHS) int months) {
        return monthlySummaryService.summary(accountId, currentUserProvider.getCurrentUser(), months);
    }
}
