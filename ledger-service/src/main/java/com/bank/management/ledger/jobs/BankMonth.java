package com.bank.management.ledger.jobs;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;

/**
 * A calendar month of the bank (Africa/Casablanca), with the instants where it starts and ends.
 * {@code sourceRef} gives the {@code {accountId}:{yyyy-MM}} reference of DESIGN §5.1.
 */
record BankMonth(YearMonth month, ZoneId zone) {

    /** The month that ended most recently: on April 1st (any time), that is March. */
    static BankMonth justEnded(Clock clock, ZoneId zone) {
        return new BankMonth(YearMonth.now(clock.withZone(zone)).minusMonths(1), zone);
    }

    Instant start() {
        return month.atDay(1).atStartOfDay(zone).toInstant();
    }

    /** The first instant after the month (exclusive end). */
    Instant end() {
        return month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
    }

    LocalDate firstDay() {
        return month.atDay(1);
    }

    LocalDate lastDay() {
        return month.atEndOfMonth();
    }

    String sourceRef(long accountId) {
        return accountId + ":" + month;
    }

    /** True once the whole month is in the past for this clock. */
    boolean hasEnded(Clock clock) {
        return !Instant.now(clock).isBefore(end());
    }
}
