package com.bank.management.ledger.statement;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;

/**
 * Task 7B.7: money in and out of an account per calendar month (Casablanca time), oldest first,
 * ending with the current month. Every month of the window is listed, with zeros when nothing
 * happened, so a chart gets one bar per month without filling gaps itself.
 */
public record MonthlySummary(long accountId, String currency, List<Month> months) {
    /**
     * @param month    written "2026-12"
     * @param moneyIn  the sum of the month's credits (deposits, money received, reversed debits)
     * @param moneyOut the sum of its debits (withdrawals, money sent, fees, reversed credits)
     * @param postings how many lines the month has on the statement
     */
    public record Month(YearMonth month, BigDecimal moneyIn, BigDecimal moneyOut, long postings) {
    }
}
