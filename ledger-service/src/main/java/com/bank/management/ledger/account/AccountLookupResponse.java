package com.bank.management.ledger.account;

/**
 * What {@code GET /api/accounts/lookup} shows (DESIGN §8.3): enough for a customer to check
 * "yes, this is the person I want to pay" before sending money, and nothing more.
 * No balance, no internal id, no owner id. The display name is the masked snapshot ("Yassine A.").
 */
public record AccountLookupResponse(
        String accountNumber,
        String ownerDisplayName,
        String currency) {
    static AccountLookupResponse from(LedgerAccount account) {
        return new AccountLookupResponse(
                account.getAccountNumber(),
                account.getOwnerDisplayName(),
                account.getCurrency());
    }
}
