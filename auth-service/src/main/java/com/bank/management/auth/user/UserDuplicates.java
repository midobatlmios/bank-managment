package com.bank.management.auth.user;

import com.bank.management.common.core.error.DuplicateException;
import java.sql.SQLException;
import java.util.Locale;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * The 409 for a value that must be unique in {@code users} (email, phone, national ID). Used by
 * signup and by the profile update.
 *
 * <p>Two layers, as explained in {@code SignupService}: a friendly {@code existsBy...} check first,
 * then, for two requests racing each other, the UNIQUE index error turned into the same 409.
 */
public final class UserDuplicates {
    private UserDuplicates() {
    }

    /** {@code field} is the request field name: "email", "phone" or "nationalId". */
    public static DuplicateException of(String field) {
        String what = switch (field) {
            case "email" -> "Email";
            case "phone" -> "Phone number";
            default -> "National ID";
        };
        return new DuplicateException(field, what + " is already registered");
    }

    /** Finds which UNIQUE index refused the row. Anything else is a real bug: returned as is, to rethrow. */
    public static RuntimeException fromConstraint(DataIntegrityViolationException e) {
        String constraint = constraintName(e);
        if (constraint.contains("uk_users_email")) {
            return of("email");
        }
        if (constraint.contains("uk_users_phone")) {
            return of("phone");
        }
        if (constraint.contains("uk_users_national_id_hmac")) {
            return of("nationalId");
        }
        return e;
    }

    private static String constraintName(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation && violation.getConstraintName() != null) {
                return violation.getConstraintName().toLowerCase(Locale.ROOT);
            }
            // MySQL error 1062 = duplicate key; its message names the index.
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062 && sql.getMessage() != null) {
                return sql.getMessage().toLowerCase(Locale.ROOT);
            }
        }
        return "";
    }
}
