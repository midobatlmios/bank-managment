package com.bank.management.fraud.check;

import com.bank.management.fraud.rule.TransferCheck;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * The body of {@code POST /internal/fraud/check}: the same fields as the ledger's own
 * {@code FraudCheckRequest}, so the two sides agree without sharing a class.
 *
 * @param transferReference the ledger's transfer reference (a UUID, 36 characters)
 */
public record FraudCheckRequest(
        @NotBlank @Size(max = 36) String transferReference,
        @NotNull @Positive Long userId,
        @NotNull @Positive Long fromAccountId,
        @NotNull @Positive Long toAccountId,
        // DECIMAL(19,2), like every amount in the bank.
        @NotNull @Positive @Digits(integer = 17, fraction = 2) BigDecimal amount) {

    TransferCheck toTransferCheck() {
        return new TransferCheck(transferReference, userId, fromAccountId, toAccountId, amount);
    }
}
