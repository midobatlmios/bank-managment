package com.bank.management.ledger.account;

import io.swagger.v3.oas.annotations.media.Schema;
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
        @Schema(example = "PREMIUM") String code,

        @NotBlank @Size(max = 100) @Schema(example = "Premium Account") String name,

        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        @Schema(example = "50.00") BigDecimal monthlyFee,

        @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2)
        @Schema(example = "1.50") BigDecimal annualInterestRate,

        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        @Schema(example = "5000.00") BigDecimal defaultOverdraftLimit,

        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        @Schema(example = "20000.00") BigDecimal defaultDailyTransferLimit,

        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        @Schema(example = "10000.00") BigDecimal defaultPerTransferLimit,

        @NotNull @Min(1) @Max(100)
        @Schema(example = "1") Integer maxAccountsPerUser,

        @NotNull @Schema(example = "true") Boolean active) {
}
