package com.bank.management.ledger.transfer;

import java.util.Locale;

/**
 * How step 6 of a new transfer protects the two accounts (DESIGN §8.5 "Optimistic mode", task 6.7).
 * The setting {@code banking.transfer.locking}; everything else in the ledger always locks.
 */
public enum TransferLocking {
    /** {@code SELECT ... FOR UPDATE} first: other transfers on the same accounts wait (the default). */
    PESSIMISTIC,
    /**
     * Plain reads; the {@code @Version} check on update catches a change made since. The loser rolls
     * back with {@code OptimisticLockingFailureException} instead of waiting.
     */
    OPTIMISTIC;

    /** Accepts the setting as written in YAML or an environment variable: {@code optimistic}, {@code PESSIMISTIC}. */
    public static TransferLocking fromSetting(String value) {
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new IllegalArgumentException(
                    "banking.transfer.locking must be pessimistic or optimistic, not " + value, exception);
        }
    }

    /** For the metrics' {@code mode} tag. */
    public String tag() {
        return name().toLowerCase(Locale.ROOT);
    }
}
