package com.bank.management.ledger.account;

import java.math.BigDecimal;
import java.time.Instant;

/** One row of the staff account search. Built directly by the query (see AccountSearchRepository). */
public record AccountSearchResult(
        long id,
        String accountNumber,
        Long ownerUserId,
        String ownerDisplayName,
        String productCode,
        String currency,
        BigDecimal balance,
        AccountStatus status,
        boolean frozen,
        Instant openedAt) {
}
