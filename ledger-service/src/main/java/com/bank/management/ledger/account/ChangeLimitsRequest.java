package com.bank.management.ledger.account;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/**
 * Body of {@code PUT /api/accounts/{id}/limits} (DESIGN §8.3). All three are required:
 * a PUT replaces the whole set, so nobody changes one limit by accident while leaving
 * an old value they didn't look at.
 */
public record ChangeLimitsRequest(
        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        @Schema(example = "8000.00") BigDecimal dailyTransferLimit,

        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        @Schema(example = "3000.00") BigDecimal perTransferLimit,

        @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2)
        @Schema(example = "500.00") BigDecimal overdraftLimit) {

    /** The same rule as the product table's {@code chk_limits}: one transfer can't exceed a whole day. */
    @Schema(hidden = true)
    @AssertTrue(message = "perTransferLimit must not exceed dailyTransferLimit")
    public boolean isPerTransferWithinDaily() {
        return dailyTransferLimit == null
                || perTransferLimit == null
                || perTransferLimit.compareTo(dailyTransferLimit) <= 0;
    }
}
