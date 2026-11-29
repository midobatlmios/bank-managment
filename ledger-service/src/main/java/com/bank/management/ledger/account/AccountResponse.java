package com.bank.management.ledger.account;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record AccountResponse(
        Long id,
        String accountNumber,
        Long ownerUserId,
        String ownerDisplayName,
        String productCode,
        String currency,
        BigDecimal balance,
        BigDecimal overdraftLimit,
        BigDecimal dailyTransferLimit,
        BigDecimal perTransferLimit,
        AccountStatus status,
        Instant openedAt,
        Instant closedAt,
        boolean frozen,
        List<AccountFreezeResponse> activeFreezes) {
    public static AccountResponse from(LedgerAccount account) {
        return from(account, false, List.of());
    }

    public static AccountResponse from(
            LedgerAccount account,
            boolean frozen,
            List<AccountFreezeResponse> activeFreezes) {
        return new AccountResponse(
                account.getId(),
                account.getAccountNumber(),
                account.getOwnerUserId(),
                account.getOwnerDisplayName(),
                account.getProduct().getCode(),
                account.getCurrency(),
                account.getBalance(),
                account.getOverdraftLimit(),
                account.getDailyTransferLimit(),
                account.getPerTransferLimit(),
                account.getStatus(),
                account.getOpenedAt(),
                account.getClosedAt(),
                frozen,
                activeFreezes);
    }
}
