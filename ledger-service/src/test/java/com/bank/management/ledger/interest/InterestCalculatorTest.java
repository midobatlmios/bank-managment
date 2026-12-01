package com.bank.management.ledger.interest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class InterestCalculatorTest {

    /** 30 days × 10,000.00 at 2 %: 600,000 / 36,500 = 16.4383… → 16.44. */
    @Test
    void knownExampleFromTheDesign() {
        assertEquals(new BigDecimal("16.44"), interest(days(30, "10000.00"), "2.00"));
    }

    /** Days at zero or below earn nothing; they are not subtracted either. */
    @Test
    void onlyPositiveDaysEarnInterest() {
        List<BigDecimal> balances = new ArrayList<>(days(15, "10000.00"));
        balances.addAll(days(10, "-500.00"));
        balances.addAll(days(5, "0.00"));

        // 15 × 10,000 × 2 / 36,500 = 8.2191… → 8.22
        assertEquals(new BigDecimal("8.22"), interest(balances, "2.00"));
    }

    /**
     * Why we round once at the end: 31 days of 100.00 at 2 % earns 0.0054… per day. Rounded every
     * day that is 0.01 × 31 = 0.31, nearly double the true 0.1698… = 0.17.
     */
    @Test
    void roundsOnceAtTheEndNotEveryDay() {
        assertEquals(new BigDecimal("0.17"), interest(days(31, "100.00"), "2.00"));
    }

    /** Banker's rounding: exactly half a cent goes to the even cent (0.005 → 0.00, 0.015 → 0.02). */
    @Test
    void halfACentRoundsToTheEvenCent() {
        // 182.50 × 1 / 36,500 = 0.005 exactly
        assertEquals(new BigDecimal("0.00"), interest(List.of(new BigDecimal("182.50")), "1.00"));
        // 547.50 × 1 / 36,500 = 0.015 exactly
        assertEquals(new BigDecimal("0.02"), interest(List.of(new BigDecimal("547.50")), "1.00"));
    }

    @Test
    void zeroRateOrNoDaysGivesZeroWithTwoDecimals() {
        assertEquals(new BigDecimal("0.00"), interest(days(30, "10000.00"), "0.00"));
        assertEquals(new BigDecimal("0.00"), interest(List.of(), "2.00"));
    }

    @Test
    void rejectsBadInput() {
        assertThrows(IllegalArgumentException.class, () -> interest(days(30, "100.00"), "-0.01"));
        assertThrows(IllegalArgumentException.class, () -> interest(days(32, "100.00"), "2.00"));
        assertThrows(NullPointerException.class, () -> interest(null, "2.00"));
        assertThrows(NullPointerException.class,
                () -> InterestCalculator.monthlyInterest(days(30, "100.00"), null));
        List<BigDecimal> withNull = new ArrayList<>(days(2, "100.00"));
        withNull.add(null);
        assertThrows(NullPointerException.class, () -> interest(withNull, "2.00"));
    }

    private static BigDecimal interest(List<BigDecimal> balances, String rate) {
        return InterestCalculator.monthlyInterest(balances, new BigDecimal(rate));
    }

    private static List<BigDecimal> days(int count, String balance) {
        return Collections.nCopies(count, new BigDecimal(balance));
    }
}
