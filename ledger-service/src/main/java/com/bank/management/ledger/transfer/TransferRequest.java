package com.bank.management.ledger.transfer;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Body of {@code POST /api/transfers} (DESIGN §8.5 step 1).
 *
 * <p>These rules only check the <em>shape</em> of the request, so a bad one fails with
 * 400 VALIDATION_FAILED before we touch the database. Rules that need data (who owns
 * the account, limits) live in {@link TransferPreCheckService}.
 */
public record TransferRequest(
        @NotNull @Positive
        @Schema(example = "42") Long fromAccountId,

        @NotNull
        @Pattern(regexp = "\\d{24}", message = "must be a 24-digit account number")
        @Schema(example = "127001000000000000015549") String toAccountNumber,

        @NotNull
        @DecimalMin(value = "0", inclusive = false, message = "must be greater than 0")
        @Digits(integer = 17, fraction = 2, message = "must have at most 2 decimal places")
        @Schema(example = "800.00") BigDecimal amount,

        @Size(max = 140)
        @Schema(example = "Rent November") String description) {
}
