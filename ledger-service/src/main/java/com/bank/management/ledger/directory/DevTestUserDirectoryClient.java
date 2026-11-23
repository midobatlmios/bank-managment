package com.bank.management.ledger.directory;

final class DevTestUserDirectoryClient implements UserDirectoryClient {
    @Override
    public UserDirectorySummary getSummary(long userId) {
        if (userId <= 0) {
            throw new IllegalArgumentException("userId must be positive");
        }
        return new UserDirectorySummary(
                userId,
                "User " + userId + ".",
                UserDirectoryStatus.ACTIVE,
                KycStatus.VERIFIED);
    }
}
