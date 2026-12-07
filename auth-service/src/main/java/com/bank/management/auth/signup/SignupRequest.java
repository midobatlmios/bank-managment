package com.bank.management.auth.signup;

import com.bank.management.auth.password.PasswordRules;
import com.bank.management.auth.user.Language;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/**
 * Body of {@code POST /auth/signup}. The rules are DESIGN §7 "Validation".
 *
 * <p>The password rules are {@link PasswordRules}, shared with reset and change-password. Each
 * broken rule gives its own message ("must contain a digit"), not one vague "invalid password".
 *
 * <p>{@code toString()} is overridden: a record prints every field by default, and this one holds
 * a password and a national ID that must never reach a log (§6.4).
 */
public record SignupRequest(
        @NotBlank @Email @Size(max = 150)
        @Schema(example = "amina.benali@example.com")
        String email,

        @PasswordRules
        @Schema(example = "Correct-Horse-7")
        String password,

        @NotBlank @Size(min = 2, max = 50)
        @Schema(example = "Amina")
        String firstName,

        @NotBlank @Size(min = 2, max = 50)
        @Schema(example = "Benali")
        String lastName,

        // E.164: "+", a country code that doesn't start with 0, at most 15 digits in all.
        @NotBlank
        @Pattern(regexp = "\\+[1-9]\\d{1,14}", message = "must be in international format, e.g. +212612345678")
        @Schema(example = "+212612345678")
        String phone,

        @NotBlank
        @Pattern(regexp = "[A-Za-z0-9]{6,12}", message = "must be 6 to 12 letters or digits")
        @Schema(example = "AB123456")
        String nationalId,

        @NotNull @Adult
        @Schema(example = "1995-04-12")
        LocalDate dateOfBirth,

        // Optional; French by default.
        @Schema(example = "FR")
        Language language) {

    @Override
    public String toString() {
        return "SignupRequest[email=<hidden>, password=<hidden>, nationalId=<hidden>, ...]";
    }
}
