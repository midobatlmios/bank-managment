package com.bank.management.ledger.account;

/** Payload of {@code account.opened} (DESIGN §11). The account number is masked. */
public record AccountOpenedEvent(
        long accountId,
        long userId,
        String accountNumber,
        String productCode) {
}
