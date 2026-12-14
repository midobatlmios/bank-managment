package com.bank.management.ledger.statement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Task 7B.6: an account's balance at the end of each bank day, oldest first. The last day is
 * today, whose value is the balance now. The list starts on the day the account was opened
 * when that is inside the asked window: there is no balance before an account exists.
 */
public record BalanceHistory(long accountId, String currency, List<Day> days) {
    /** The balance after the day's last posting, or the day before's when it had none. */
    public record Day(LocalDate date, BigDecimal balance) {
    }
}
