package com.bank.management.auth.password;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /auth/forgot-password}. */
public record ForgotPasswordRequest(
        @NotBlank @Email @Size(max = 150) @Schema(example = "amina.benali@example.com") String email) {

    @Override
    public String toString() {
        return "ForgotPasswordRequest[email=<hidden>]";
    }
}
