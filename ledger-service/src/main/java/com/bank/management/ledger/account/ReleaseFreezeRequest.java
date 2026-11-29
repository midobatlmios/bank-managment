package com.bank.management.ledger.account;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

public record ReleaseFreezeRequest(
        @Size(max = 500) @Schema(example = "Customer confirmed the payments were theirs") String note) {
}
