package com.bank.management.ledger.directory;

public record UserDirectorySummary(
        long id,
        String displayName,
        UserDirectoryStatus status,
        KycStatus kycStatus) {
}
