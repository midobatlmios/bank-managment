package com.bank.management.ledger.account;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import org.springframework.data.domain.Sort;

/**
 * Body of {@code POST /api/accounts/search} (staff). Every filter is optional; they combine with AND.
 *
 * <p>{@code sortBy} accepts only a few known fields. A client's text is never passed straight
 * into ORDER BY: an unknown name would fail deep in the query, or sort by a column we never
 * meant to expose.
 */
public record AccountSearchRequest(
        @Pattern(regexp = "\\d{24}", message = "must be a 24-digit account number") @Schema(example = "127001000000000000015549") String accountNumber,
        @Positive @Schema(example = "15") Long ownerUserId,
        @Schema(example = "ACTIVE") AccountStatus status,
        @Size(max = 30) @Schema(example = "CURRENT") String productCode,
        @Schema(example = "false") Boolean frozen,
        @Digits(integer = 17, fraction = 2) @Schema(example = "0.00") BigDecimal minBalance,
        @Digits(integer = 17, fraction = 2) @Schema(example = "10000.00") BigDecimal maxBalance,
        @Min(0) @Schema(example = "0") Integer page,
        @Min(1) @Max(100) @Schema(example = "20") Integer size,
        @Pattern(regexp = "openedAt|balance|accountNumber",
                message = "must be one of openedAt, balance, accountNumber") @Schema(example = "balance") String sortBy,
        @Schema(example = "DESC") Sort.Direction direction) {

    @Schema(hidden = true)
    @AssertTrue(message = "minBalance must not be greater than maxBalance")
    public boolean isBalanceRangeValid() {
        return minBalance == null || maxBalance == null || minBalance.compareTo(maxBalance) <= 0;
    }
}
