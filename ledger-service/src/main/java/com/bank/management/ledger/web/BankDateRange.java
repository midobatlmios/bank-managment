package com.bank.management.ledger.web;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Turns {@code ?from=2026-11-01&to=2026-11-28} (bank days in Casablanca) into the instants
 * the database compares against: {@code [start of "from", start of the day after "to")}.
 * So "to" includes that whole day. Either end may be null, meaning "no limit".
 *
 * <p>One place for this rule, so every list filters dates the same way.
 */
public record BankDateRange(Instant start, Instant end) {
    public static BankDateRange of(LocalDate from, LocalDate to, ZoneId zone) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "from must not be after to");
        }
        return new BankDateRange(
                from == null ? null : from.atStartOfDay(zone).toInstant(),
                to == null ? null : to.plusDays(1).atStartOfDay(zone).toInstant());
    }
}
