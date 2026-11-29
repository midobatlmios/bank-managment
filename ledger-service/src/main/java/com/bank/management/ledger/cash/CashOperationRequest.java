package com.bank.management.ledger.cash;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

public record CashOperationRequest(
        @NotNull @Positive @Schema(example = "42") Long accountId,
        @NotNull
                @Positive
                @DecimalMax("1000000.00")
                @Digits(integer = 7, fraction = 2)
                @Schema(example = "1000.00") BigDecimal amount) {
}
