package com.bank.management.ledger.transfer;

/** Payload of {@code transfer.held} (DESIGN §11). */
public record TransferHeldEvent(
        String transferRef,
        long userId,
        HoldReason holdReason) {
}
