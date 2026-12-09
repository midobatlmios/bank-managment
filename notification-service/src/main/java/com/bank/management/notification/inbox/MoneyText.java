package com.bank.management.notification.inbox;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;

/**
 * An amount as a person reads it: {@code 1 234,50 MAD} in French, {@code 1,234.50 MAD} in English.
 *
 * <p>Done in Java, not in the template, so it always works from the exact {@link BigDecimal}: a
 * double would print {@code 300.1} for 300.10, and lose digits on a big amount.
 */
public final class MoneyText {
    private MoneyText() {
    }

    public static String format(BigDecimal amount, String currency, NotificationLanguage language) {
        DecimalFormat format = (DecimalFormat) NumberFormat.getNumberInstance(language.locale());
        format.setDecimalFormatSymbols(DecimalFormatSymbols.getInstance(language.locale()));
        format.setParseBigDecimal(true);
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        format.setRoundingMode(RoundingMode.HALF_EVEN);
        return format.format(amount) + " " + currency;
    }
}
