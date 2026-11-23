package com.bank.management.ledger.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateFreezeRequest(
        @NotBlank @Size(max = 500) String reason) {
}
