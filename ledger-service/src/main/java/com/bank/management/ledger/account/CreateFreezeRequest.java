package com.bank.management.ledger.account;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateFreezeRequest(
        @NotBlank @Size(max = 500) @Schema(example = "Customer reported a stolen card") String reason) {
}
