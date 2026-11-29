package com.bank.management.ledger.cash;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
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
@Tag(name = "Cash desk")
@RequestMapping("/api/cash")
public class CashController {
    private final CashOperationService cashOperationService;

    public CashController(CashOperationService cashOperationService) {
        this.cashOperationService = cashOperationService;
    }

    @PostMapping("/deposits")
    @PreAuthorize("hasRole('EMPLOYEE')")
    @Operation(summary = "Cash deposit (employee); 50,000 or more waits for a second employee")
    public ResponseEntity<CashOperationResponse> deposit(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CashOperationRequest request) {
        CashOperationResult result = cashOperationService.deposit(idempotencyKey, request);
        return ResponseEntity.status(result.httpStatus()).body(result.body());
    }

    @PostMapping("/withdrawals")
    @PreAuthorize("hasRole('EMPLOYEE')")
    @Operation(summary = "Cash withdrawal (employee); 50,000 or more waits for a second employee")
    public ResponseEntity<CashOperationResponse> withdraw(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CashOperationRequest request) {
        CashOperationResult result = cashOperationService.withdraw(idempotencyKey, request);
        return ResponseEntity.status(result.httpStatus()).body(result.body());
    }

    @GetMapping("/operations")
    @PreAuthorize("hasAnyRole('EMPLOYEE', 'ADMIN')")
    @Operation(summary = "List cash operations by status (staff)")
    public List<CashOperationResponse> findOperations(
            @RequestParam(defaultValue = "PENDING_APPROVAL") CashOperationStatus status) {
        return cashOperationService.findOperations(status);
    }

    @PostMapping("/operations/{id}/approve")
    @PreAuthorize("hasAnyRole('EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Approve a pending cash operation (not the requester)")
    public ResponseEntity<CashOperationResponse> approve(
            @PathVariable long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        CashOperationResult result = cashOperationService.approve(id, idempotencyKey);
        return ResponseEntity.status(result.httpStatus()).body(result.body());
    }

    @PostMapping("/operations/{id}/reject")
    @PreAuthorize("hasAnyRole('EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Reject a pending cash operation (not the requester)")
    public ResponseEntity<CashOperationResponse> reject(
            @PathVariable long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        CashOperationResult result = cashOperationService.reject(id, idempotencyKey);
        return ResponseEntity.status(result.httpStatus()).body(result.body());
    }
}
