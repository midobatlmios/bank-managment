package com.bank.management.auth.password;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /auth/change-password}. The current password is only checked against the
 * stored hash, not against today's rules (an old password may predate them).
 */
public record ChangePasswordRequest(
        @NotBlank @Size(max = 200) @Schema(example = "Correct-Horse-7") String currentPassword,
        @PasswordRules @Schema(example = "New-Horse-Battery-8") String newPassword) {

    @Override
    public String toString() {
        return "ChangePasswordRequest[currentPassword=<hidden>, newPassword=<hidden>]";
    }
}
