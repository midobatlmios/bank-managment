package com.bank.management.ledger.cash;

import java.math.BigDecimal;
import java.time.Instant;

public record CashOperationResponse(
        long id,
        String reference,
        CashOperationType type,
        long accountId,
        BigDecimal amount,
        String currency,
        CashOperationStatus status,
        long requestedBy,
        Long approvedBy,
        String failureCode,
        Long journalEntryId,
        Instant createdAt,
        Instant updatedAt) {

    public static CashOperationResponse from(CashOperation operation) {
        return new CashOperationResponse(
                operation.getId(),
                operation.getReference(),
                operation.getType(),
                operation.getAccountId(),
                operation.getAmount(),
                operation.getCurrency(),
                operation.getStatus(),
                operation.getRequestedBy(),
                operation.getApprovedBy(),
                operation.getFailureCode(),
                operation.getJournalEntryId(),
                operation.getCreatedAt(),
                operation.getUpdatedAt());
    }
}
