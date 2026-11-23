package com.bank.management.ledger.journal;

import java.math.BigDecimal;
import java.util.Objects;

public record PostingLine(long accountId, PostingDirection direction, BigDecimal amount) {
    public PostingLine {
        if (accountId <= 0) {
            throw new IllegalArgumentException("accountId must be positive");
        }
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(amount, "amount");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("posting amount must be positive");
        }
        if (amount.scale() > 2) {
            throw new IllegalArgumentException("posting amount must have at most 2 decimal places");
        }
        if (amount.precision() - amount.scale() > 17) {
            throw new IllegalArgumentException("posting amount exceeds DECIMAL(19,2)");
        }
    }
}
