package com.bank.management.ledger.account;

/** Payload of {@code account.frozen} and {@code account.unfrozen} (DESIGN §11). */
public record AccountFreezeEvent(
        long accountId,
        long userId,
        FreezeType freezeType) {
}
