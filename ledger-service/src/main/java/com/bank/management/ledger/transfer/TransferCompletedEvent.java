package com.bank.management.ledger.transfer;

import java.math.BigDecimal;

/** Payload of {@code transfer.completed} (DESIGN §11). */
public record TransferCompletedEvent(
        String transferRef,
        long userId,
        long fromAccountId,
        long toAccountId,
        long toUserId,
        BigDecimal amount,
        String currency,
        String fraudDecision) {
}
