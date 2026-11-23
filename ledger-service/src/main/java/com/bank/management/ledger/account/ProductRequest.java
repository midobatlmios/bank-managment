package com.bank.management.ledger.account;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record ProductRequest(
        @NotBlank @Size(max = 30)
        @Pattern(regexp = "[A-Z][A-Z0-9_]*", message = "code must contain uppercase letters, digits, or underscores")
        String code,

        @NotBlank @Size(max = 100) String name,

        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        BigDecimal monthlyFee,

        @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2)
        BigDecimal annualInterestRate,

        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        BigDecimal defaultOverdraftLimit,

        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        BigDecimal defaultDailyTransferLimit,

        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        BigDecimal defaultPerTransferLimit,

        @NotNull @Min(1) @Max(100)
        Integer maxAccountsPerUser,

        @NotNull Boolean active) {
}
