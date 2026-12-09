package com.bank.management.ledger.transfer;

import java.math.BigDecimal;

/** Payload of {@code transfer.failed} (DESIGN §11). {@code code} is the failure code, e.g. INSUFFICIENT_FUNDS. */
public record TransferFailedEvent(
        String transferRef,
        long userId,
        long fromAccountId,
        long toAccountId,
        BigDecimal amount,
        String currency,
        String code) {
}
