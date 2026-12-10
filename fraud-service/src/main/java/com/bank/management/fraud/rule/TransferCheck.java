package com.bank.management.fraud.rule;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * What the ledger asks about before moving money (DESIGN §9): the input of every rule.
 *
 * @param amount always positive, in MAD, scale 2 like everywhere in the bank
 */
public record TransferCheck(
        String transferReference,
        long userId,
        long fromAccountId,
        long toAccountId,
        BigDecimal amount) {

    public TransferCheck {
        Objects.requireNonNull(transferReference, "transferReference");
        Objects.requireNonNull(amount, "amount");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
    }
}
