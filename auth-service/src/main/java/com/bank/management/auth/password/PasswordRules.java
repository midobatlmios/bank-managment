package com.bank.management.auth.password;

import com.bank.management.auth.signup.FitsBcrypt;
import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The password rules of DESIGN §7 in one annotation: at least 10 characters, an upper-case
 * letter, a lower-case letter, a digit, and at most 72 bytes (BCrypt's limit, see {@link FitsBcrypt}).
 *
 * <p>Used for every new password: signup, reset and change. One definition means the rules can't
 * drift apart. This is a <i>composed</i> constraint: each rule below still reports its own message
 * ("must contain a digit"), on the field that carries {@code @PasswordRules}.
 *
 * <p>"Not equal to the current one" needs the stored hash, so the password service checks it.
 */
@Documented
@Constraint(validatedBy = {})
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@NotNull
@Size(min = 10, max = 72)
@FitsBcrypt
@Pattern(regexp = "(?s).*\\p{Lu}.*", message = "must contain an upper-case letter")
@Pattern(regexp = "(?s).*\\p{Ll}.*", message = "must contain a lower-case letter")
@Pattern(regexp = "(?s).*\\d.*", message = "must contain a digit")
public @interface PasswordRules {
    String message() default "is not a valid password";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
