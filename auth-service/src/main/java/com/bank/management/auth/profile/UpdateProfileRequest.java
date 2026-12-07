package com.bank.management.auth.profile;

import com.bank.management.auth.signup.Adult;
import com.bank.management.auth.user.Language;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/**
 * Body of {@code PUT /api/users/me}. PUT replaces the editable part of the profile, so every field
 * is required; the rules are the same as at signup (DESIGN §7).
 *
 * <p>Not here on purpose: email (it's the login, changing it needs a confirmation flow) and
 * national ID (part of the identity check, staff only).
 */
public record UpdateProfileRequest(
        @NotBlank @Size(min = 2, max = 50) @Schema(example = "Amina") String firstName,
        @NotBlank @Size(min = 2, max = 50) @Schema(example = "Benali") String lastName,
        @NotNull @Adult @Schema(example = "1995-04-12") LocalDate dateOfBirth,
        @NotBlank
        @Pattern(regexp = "\\+[1-9]\\d{1,14}", message = "must be in international format, e.g. +212612345678")
        @Schema(example = "+212612345678")
        String phone,
        @NotNull @Schema(example = "FR") Language language) {
}
