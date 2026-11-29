package com.bank.management.ledger.transfer;

/** HTTP status + body, so a replayed request can return exactly what the first one did. */
public record TransferResult(int httpStatus, TransferResponse body) {
}
