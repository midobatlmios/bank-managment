package com.bank.management.ledger.journal;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/journal-entries/{id}/reverse} (DESIGN §8.3): why the entry is wrong. */
public record ReverseEntryRequest(
        @NotBlank @Size(min = 5, max = 500) @Schema(example = "Deposit was booked on the wrong account") String reason) {
}
