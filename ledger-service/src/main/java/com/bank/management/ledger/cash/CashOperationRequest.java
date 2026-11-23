package com.bank.management.ledger.cash;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

public record CashOperationRequest(
        @NotNull @Positive Long accountId,
        @NotNull
                @Positive
                @DecimalMax("1000000.00")
                @Digits(integer = 7, fraction = 2)
                BigDecimal amount) {
}
