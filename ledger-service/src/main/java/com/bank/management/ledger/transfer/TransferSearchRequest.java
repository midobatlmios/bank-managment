package com.bank.management.ledger.transfer;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import java.time.LocalDate;

/**
 * Body of {@code POST /api/transfers/search} (staff). Every field is optional.
 * {@code from}/{@code to} are bank days (Casablanca), both included.
 */
public record TransferSearchRequest(
        @Positive @Schema(example = "15") Long userId,
        @Positive @Schema(example = "42") Long accountId,
        @Schema(example = "ON_HOLD") TransferStatus status,
        @Schema(example = "2026-11-01") LocalDate from,
        @Schema(example = "2026-11-30") LocalDate to,
        @Min(0) @Schema(example = "0") Integer page,
        @Min(1) @Max(100) @Schema(example = "20") Integer size) {
}
