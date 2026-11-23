package com.bank.management.ledger.account;

import java.time.Instant;

public record AccountFreezeResponse(
        Long id,
        long accountId,
        FreezeType type,
        String reason,
        String externalRef,
        Long createdBy,
        Instant createdAt,
        Instant releasedAt,
        Long releasedBy,
        String releaseNote) {
    public static AccountFreezeResponse from(AccountFreeze freeze) {
        return new AccountFreezeResponse(
                freeze.getId(),
                freeze.getAccountId(),
                freeze.getType(),
                freeze.getReason(),
                freeze.getExternalRef(),
                freeze.getCreatedBy(),
                freeze.getCreatedAt(),
                freeze.getReleasedAt(),
                freeze.getReleasedBy(),
                freeze.getReleaseNote());
    }
}
