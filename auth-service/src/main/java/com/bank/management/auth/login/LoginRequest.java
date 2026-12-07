package com.bank.management.auth.login;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /auth/login}. Only "present and not absurdly long": the password rules of
 * signup are not checked here, because they could change while old passwords stay valid, and
 * telling an attacker "this can't be a valid password" would only help them.
 */
public record LoginRequest(
        @NotBlank @Size(max = 150) @Schema(example = "amina.benali@example.com") String email,
        @NotBlank @Size(max = 200) @Schema(example = "Correct-Horse-7") String password) {

    @Override
    public String toString() {
        return "LoginRequest[email=<hidden>, password=<hidden>]";
    }
}
