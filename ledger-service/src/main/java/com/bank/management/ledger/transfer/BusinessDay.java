package com.bank.management.ledger.transfer;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * "Today" for the daily limit, as a [start, end) range of instants.
 *
 * <p>Why not just the UTC date: the bank's day runs midnight to midnight in Casablanca
 * ({@code banking.business-time-zone}). Times are stored in UTC, so a transfer at 00:30
 * Casablanca time can still have yesterday's date in UTC. We work out where the local day
 * starts and ends, then compare instants, which are the same in every zone.
 */
record BusinessDay(Instant start, Instant end) {
    static BusinessDay containing(Instant moment, ZoneId zone) {
        LocalDate localDate = moment.atZone(zone).toLocalDate();
        return new BusinessDay(
                localDate.atStartOfDay(zone).toInstant(),
                localDate.plusDays(1).atStartOfDay(zone).toInstant());
    }
}
