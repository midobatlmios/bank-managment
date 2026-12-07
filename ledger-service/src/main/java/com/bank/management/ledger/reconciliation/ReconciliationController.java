package com.bank.management.ledger.reconciliation;

import com.bank.management.common.web.page.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * DESIGN §8.7, admin only. Running a reconciliation moves no money and changes nothing it
 * checks, so it needs no Idempotency-Key: running it twice just gives two runs.
 */
@RestController
@Tag(name = "Admin")
@RequestMapping("/api/admin/reconciliation")
public class ReconciliationController {
    private final ReconciliationService reconciliationService;

    public ReconciliationController(ReconciliationService reconciliationService) {
        this.reconciliationService = reconciliationService;
    }

    /** 201: a new run (a new row) is created. The body says OK, MISMATCH or ERROR. */
    @PostMapping("/run")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Run the reconciliation now (admin)")
    public ReconciliationRunResponse run() {
        return reconciliationService.run();
    }

    @GetMapping("/runs")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Past reconciliation runs, newest first (admin)")
    public PageResponse<ReconciliationRunResponse> runs(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return reconciliationService.findRuns(page, size);
    }
}
