package com.bank.management.ledger.transfer;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.bank.management.ledger.security.CurrentUserProvider;
import com.bank.management.common.web.page.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Transfers")
@RequestMapping("/api/transfers")
public class TransferController {
    private final TransferService transferService;
    private final TransferQueryService queryService;
    private final TransferTransactionService transactionService;
    private final CurrentUserProvider currentUserProvider;

    public TransferController(
            TransferService transferService,
            TransferQueryService queryService,
            TransferTransactionService transactionService,
            CurrentUserProvider currentUserProvider) {
        this.transferService = transferService;
        this.queryService = queryService;
        this.transactionService = transactionService;
        this.currentUserProvider = currentUserProvider;
    }

    /**
     * 201 COMPLETED, 202 ON_HOLD, or an error (422 for FAILED / REJECTED).
     * The header is optional here only so that a missing key gives our own
     * 400 VALIDATION_FAILED body (from IdempotencyKeys) instead of Spring's generic one.
     */
    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "Send money (customer): 201 done, 202 on hold, 422 failed or rejected")
    public ResponseEntity<TransferResponse> create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody TransferRequest request) {
        TransferResult result = transferService.create(userId(), idempotencyKey, request);
        return ResponseEntity.status(result.httpStatus()).body(result.body());
    }

    /** Declared before /{id} only for readability: Spring prefers the literal path anyway. */
    @GetMapping("/my")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "List my transfers")
    public PageResponse<TransferResponse> findMine(
            @RequestParam(required = false) TransferStatus status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queryService.findMine(userId(), status, from, to, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Get one transfer (owner or staff)")
    public TransferResponse findById(@PathVariable long id) {
        return queryService.findById(id, currentUserProvider.getCurrentUser());
    }

    /**
     * The address in a transfer notification (DESIGN §10). Events name a transfer by its reference,
     * the same in every service, so that is all notification-service knows; ids stay in the ledger.
     */
    @GetMapping("/by-reference/{reference}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Get one transfer by its reference (owner or staff)")
    public TransferResponse findByReference(@PathVariable String reference) {
        return queryService.findByReference(reference, currentUserProvider.getCurrentUser());
    }

    /** Owner only. Staff don't cancel holds; they resolve them through the fraud workflow. */
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "Cancel my transfer while it is on hold")
    public TransferResponse cancel(@PathVariable long id) {
        return transactionService.cancel(id, userId());
    }

    /** A POST, not a GET, so filters can grow without a long query string (DESIGN §8.3). */
    @PostMapping("/search")
    @PreAuthorize("hasAnyRole('EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Search transfers (staff)")
    public PageResponse<TransferResponse> search(@Valid @RequestBody TransferSearchRequest request) {
        return queryService.search(request);
    }

    private long userId() {
        return currentUserProvider.getCurrentUser().userId();
    }
}
