package com.bank.management.common.core.money;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyTest {
    @Test
    void requiresAmountAndCurrency() {
        assertThrows(NullPointerException.class, () -> new Money(null, "MAD"));
        assertThrows(NullPointerException.class, () -> new Money(BigDecimal.ONE, null));
    }

    @Test
    void rejectsAmountsWithMoreThanTwoDecimalPlaces() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new Money(new BigDecimal("1.000"), "MAD"));
    }

    @Test
    void addsAndSubtractsAmountsInTheSameCurrency() {
        Money starting = new Money(new BigDecimal("10.25"), "MAD");
        Money difference = new Money(new BigDecimal("2.5"), "MAD");

        assertEquals(new Money(new BigDecimal("12.75"), "MAD"), starting.plus(difference));
        assertEquals(new Money(new BigDecimal("7.75"), "MAD"), starting.minus(difference));
    }

    @Test
    void rejectsArithmeticAcrossCurrencies() {
        Money mad = new Money(BigDecimal.ONE, "MAD");
        Money usd = new Money(BigDecimal.ONE, "USD");

        assertThrows(IllegalArgumentException.class, () -> mad.plus(usd));
        assertThrows(IllegalArgumentException.class, () -> mad.minus(usd));
    }

    @Test
    void detectsNegativeAmounts() {
        assertTrue(new Money(new BigDecimal("-0.01"), "MAD").isNegative());
        assertFalse(new Money(BigDecimal.ZERO, "MAD").isNegative());
    }

    @Test
    void equalityIgnoresTrailingZeroes() {
        Money shortScale = new Money(new BigDecimal("1.2"), "MAD");
        Money fullScale = new Money(new BigDecimal("1.20"), "MAD");

        assertEquals(shortScale, fullScale);
        assertEquals(shortScale.hashCode(), fullScale.hashCode());
    }
}
