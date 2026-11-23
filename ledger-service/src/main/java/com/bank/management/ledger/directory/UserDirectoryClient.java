package com.bank.management.ledger.directory;

public interface UserDirectoryClient {
    UserDirectorySummary getSummary(long userId);
}
