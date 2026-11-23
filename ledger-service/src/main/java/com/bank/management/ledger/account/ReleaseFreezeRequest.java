package com.bank.management.ledger.account;

import jakarta.validation.constraints.Size;

public record ReleaseFreezeRequest(
        @Size(max = 500) String note) {
}
