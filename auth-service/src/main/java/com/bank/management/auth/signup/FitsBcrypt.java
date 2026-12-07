package com.bank.management.auth.signup;

import com.bank.management.auth.crypto.BcryptLimit;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The password is at most 72 bytes in UTF-8 (see {@link BcryptLimit}). {@code @Size(max = 72)}
 * counts characters, so "é" × 40 passes it while being 80 bytes, and BCrypt would throw (a 500).
 */
@Documented
@Constraint(validatedBy = FitsBcrypt.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface FitsBcrypt {
    String message() default "is too long (accented letters and symbols count double or more)";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<FitsBcrypt, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || BcryptLimit.fits(value);
        }
    }
}
