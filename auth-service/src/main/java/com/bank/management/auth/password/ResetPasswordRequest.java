package com.bank.management.auth.password;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /auth/reset-password}: the token from the email link and the new password. */
public record ResetPasswordRequest(
        @NotBlank @Size(max = 100) @Schema(example = "S_6XQZYWnKDBsLbWjqzkcFDaFoFXR-Hrvod7U19BWbU") String token,
        @PasswordRules @Schema(example = "New-Horse-Battery-8") String newPassword) {

    @Override
    public String toString() {
        return "ResetPasswordRequest[token=<hidden>, newPassword=<hidden>]";
    }
}
