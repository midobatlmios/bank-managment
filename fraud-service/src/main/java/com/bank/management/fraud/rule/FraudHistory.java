package com.bank.management.fraud.rule;

import java.time.Instant;

/**
 * The past, as the rules need it (DESIGN §9, "Data source" column).
 *
 * <p>Why an interface instead of SQL inside each rule: a rule stays a few lines of plain Java that a
 * unit test can run with made-up history, no database. {@link JdbcFraudHistory} answers for real.
 */
public interface FraudHistory {

    /** Pre-checks for transfers from this account at or after {@code since} (VELOCITY). */
    int countChecksSince(long fromAccountId, Instant since);

    /** True if a transfer from → to has ever COMPLETED (NEW_DESTINATION). */
    boolean hasCompletedTransfer(long fromAccountId, long toAccountId);

    /**
     * FAILED or REJECTED transfers from this account at or after {@code since}, not counting the
     * customer's own cancellations (REPEATED_FAILURES).
     */
    int countFailuresSince(long fromAccountId, Instant since);
}
