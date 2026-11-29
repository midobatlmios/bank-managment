package com.bank.management.ledger.account;

/** Payload of {@code account.closed} (DESIGN §11). */
public record AccountClosedEvent(long accountId, long userId) {
}
