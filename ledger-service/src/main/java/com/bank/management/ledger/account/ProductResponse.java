package com.bank.management.ledger.account;

import java.math.BigDecimal;
import java.time.Instant;

public record ProductResponse(
        Long id,
        String code,
        String name,
        BigDecimal monthlyFee,
        BigDecimal annualInterestRate,
        BigDecimal defaultOverdraftLimit,
        BigDecimal defaultDailyTransferLimit,
        BigDecimal defaultPerTransferLimit,
        Integer maxAccountsPerUser,
        boolean active,
        Instant createdAt,
        Instant updatedAt) {
    public static ProductResponse from(AccountProduct product) {
        return new ProductResponse(
                product.getId(),
                product.getCode(),
                product.getName(),
                product.getMonthlyFee(),
                product.getAnnualInterestRate(),
                product.getDefaultOverdraftLimit(),
                product.getDefaultDailyTransferLimit(),
                product.getDefaultPerTransferLimit(),
                product.getMaxAccountsPerUser(),
                product.getActive(),
                product.getCreatedAt(),
                product.getUpdatedAt());
    }
}
