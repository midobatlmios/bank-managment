package com.bank.management.ledger.directory;

/** What the ledger needs to know about a user; auth-service owns the data (DESIGN §8.4). */
public interface UserDirectoryClient {
    /**
     * A network call: never make it inside a database transaction.
     *
     * @throws com.bank.management.common.core.error.NotFoundException if the user doesn't exist
     * @throws com.bank.management.common.core.error.BusinessException {@code SERVICE_UNAVAILABLE} if
     *     auth-service gave no usable answer. "We don't know" is never treated as "yes".
     */
    UserDirectorySummary getSummary(long userId);
}
