package com.bank.management.ledger.admin;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** {@code GET /api/admin/stats} (DESIGN §8.3). Days are bank days (Casablanca). */
public record AdminStats(
        LocalDate from,
        LocalDate to,
        List<AccountCount> accountsByProductAndStatus,
        List<TransferTotal> transfersByStatus,
        List<DailyVolume> volumePerDay) {

    public record AccountCount(String productCode, String status, long count) {
    }

    /** All transfers ever, per status; {@code amount} is their total. */
    public record TransferTotal(String status, long count, BigDecimal amount) {
    }

    /** COMPLETED transfers per day, by the day the money moved. Days with none show 0. */
    public record DailyVolume(LocalDate date, long transfers, BigDecimal amount) {
    }
}
