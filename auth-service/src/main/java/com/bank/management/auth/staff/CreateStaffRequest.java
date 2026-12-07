package com.bank.management.auth.staff;

import com.bank.management.auth.user.Language;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/staff} (ADMIN). No password: the server makes a random temporary one
 * and shows it once in the answer (see {@link TemporaryPasswords}).
 */
public record CreateStaffRequest(
        @NotBlank @Email @Size(max = 150) @Schema(example = "karim.idrissi@bank.example") String email,
        @NotBlank @Size(min = 2, max = 50) @Schema(example = "Karim") String firstName,
        @NotBlank @Size(min = 2, max = 50) @Schema(example = "Idrissi") String lastName,
        @NotNull @Pattern(regexp = "EMPLOYEE|ADMIN", message = "must be EMPLOYEE or ADMIN")
        @Schema(example = "EMPLOYEE") String role,
        @Schema(example = "FR") Language language) {
}
