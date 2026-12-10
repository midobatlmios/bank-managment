package com.bank.management.fraud.rule;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Made-up history for unit tests: no database. Records the times it is given, so a test can also check
 * that a rule looks back over the right window.
 */
final class FakeHistory implements FraudHistory {
    private final List<Instant> checks = new ArrayList<>();
    private final List<Instant> failures = new ArrayList<>();
    private final Set<String> completedPairs = new HashSet<>();

    FakeHistory check(Instant at) {
        checks.add(at);
        return this;
    }

    FakeHistory failure(Instant at) {
        failures.add(at);
        return this;
    }

    FakeHistory completed(long from, long to) {
        completedPairs.add(from + "->" + to);
        return this;
    }

    /** One account only in these tests, so the account id is not used for counting. */
    @Override
    public int countChecksSince(long fromAccountId, Instant since) {
        return (int) checks.stream().filter(at -> !at.isBefore(since)).count();
    }

    @Override
    public boolean hasCompletedTransfer(long fromAccountId, long toAccountId) {
        return completedPairs.contains(fromAccountId + "->" + toAccountId);
    }

    @Override
    public int countFailuresSince(long fromAccountId, Instant since) {
        return (int) failures.stream().filter(at -> !at.isBefore(since)).count();
    }
}
