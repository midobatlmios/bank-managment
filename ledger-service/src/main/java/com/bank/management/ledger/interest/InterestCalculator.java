package com.bank.management.ledger.interest;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * The monthly interest formula (DESIGN §8.6). Pure calculation: no database, no clock, so it can
 * be tested with plain numbers. The monthly job (task 2.11) reads the daily closing balances and
 * the product's rate, calls this, and posts the result only if it is greater than zero.
 *
 * <pre>
 * interest = Σ (positive daily closing balance × annual rate / 100 / 365), rounded HALF_EVEN to 2 decimals
 * </pre>
 */
public final class InterestCalculator {
    /** 100 (rate is a percentage) × 365 (days in a year, also in leap years: a documented choice). */
    private static final BigDecimal PERCENT_DAYS = BigDecimal.valueOf(36_500);

    private InterestCalculator() {
    }

    /**
     * Why the division happens once, at the end: rounding every day to cents and then adding
     * would lose (or invent) up to half a cent per day. Here {@code balance × rate} is exact in
     * BigDecimal, the days are added exactly, and the only rounding is the final one.
     *
     * <p>Why HALF_EVEN ("banker's rounding"): a value exactly halfway (x.xx5) goes to the even
     * cent, so over many accounts the rounding goes up as often as down and adds no bias.
     *
     * @param dailyClosingBalances one closing balance per day of the month; days with a negative
     *     or zero balance earn nothing (an overdraft is not "saved" money)
     * @param annualRatePercent the product's {@code annual_interest_rate}, e.g. 2.00 for 2 %
     * @return the interest for the month, scale 2, never negative
     */
    public static BigDecimal monthlyInterest(List<BigDecimal> dailyClosingBalances, BigDecimal annualRatePercent) {
        Objects.requireNonNull(dailyClosingBalances, "dailyClosingBalances");
        Objects.requireNonNull(annualRatePercent, "annualRatePercent");
        if (annualRatePercent.signum() < 0) {
            throw new IllegalArgumentException("annual interest rate must not be negative");
        }
        if (dailyClosingBalances.size() > 31) {
            throw new IllegalArgumentException("a month has at most 31 daily balances");
        }

        BigDecimal positiveBalanceDays = BigDecimal.ZERO;
        for (BigDecimal balance : dailyClosingBalances) {
            Objects.requireNonNull(balance, "daily closing balance");
            if (balance.signum() > 0) {
                positiveBalanceDays = positiveBalanceDays.add(balance);
            }
        }
        return positiveBalanceDays
                .multiply(annualRatePercent)
                .divide(PERCENT_DAYS, 2, RoundingMode.HALF_EVEN);
    }
}
