package com.bank.management.ledger.transfer;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * What the customer gets back. It shows the public {@code reference} (DESIGN §12), and only
 * ids the customer already knows: their own source account, and the transfer's own id
 * (used by {@code GET /api/transfers/{id}}). The destination's internal id is not shown.
 *
 * <p>The fraud decision and score are not shown: telling a customer how the fraud rules scored
 * them would help someone learn to get around them. Only the hold reason is shown.
 */
public record TransferResponse(
        long id,
        String reference,
        TransferStatus status,
        long fromAccountId,
        BigDecimal amount,
        String currency,
        String description,
        HoldReason holdReason,
        Instant holdExpiresAt,
        String failureCode,
        Instant createdAt,
        Instant completedAt) {
    static TransferResponse from(Transfer transfer) {
        return new TransferResponse(
                transfer.getId(),
                transfer.getReference(),
                transfer.getStatus(),
                transfer.getFromAccountId(),
                transfer.getAmount(),
                transfer.getCurrency(),
                transfer.getDescription(),
                transfer.getHoldReason(),
                transfer.getHoldExpiresAt(),
                transfer.getFailureCode(),
                transfer.getCreatedAt(),
                transfer.getCompletedAt());
    }
}
