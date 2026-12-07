package com.bank.management.auth.signup;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;

/**
 * Checks {@link Adult}. Spring builds validators through its own factory, so this one can get the
 * {@code Clock} bean injected: a test pins "today" instead of depending on the real date.
 *
 * <p>"Today" is the bank's calendar day in Casablanca (DESIGN §3, rule 7), not UTC: at 00:30 in
 * Casablanca it's still yesterday in UTC, and a customer turning 18 today would be refused.
 *
 * <p>{@code plusYears(18)} handles 29 February: someone born on 29 Feb 2008 turns 18 on 28 Feb 2026.
 */
public class AdultValidator implements ConstraintValidator<Adult, LocalDate> {
    static final int MINIMUM_AGE = 18;

    private final Clock clock;
    private final ZoneId businessZone;

    public AdultValidator(Clock clock, @Value("${banking.business-time-zone}") String businessZone) {
        this.clock = clock;
        this.businessZone = ZoneId.of(businessZone);
    }

    @Override
    public boolean isValid(LocalDate dateOfBirth, ConstraintValidatorContext context) {
        if (dateOfBirth == null) {
            return true;
        }
        LocalDate today = LocalDate.now(clock.withZone(businessZone));
        return !dateOfBirth.plusYears(MINIMUM_AGE).isAfter(today);
    }
}
