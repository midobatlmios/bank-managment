package com.bank.management.ledger.transfer;

import java.math.BigDecimal;

/** Payload of {@code transfer.rejected} (DESIGN §11). */
public record TransferRejectedEvent(
        String transferRef,
        long userId,
        long fromAccountId,
        long toAccountId,
        BigDecimal amount,
        String currency) {
}
