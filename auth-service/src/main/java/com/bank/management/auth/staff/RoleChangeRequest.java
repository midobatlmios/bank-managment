package com.bank.management.auth.staff;

import com.bank.management.auth.user.Role;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Body of {@code PUT /api/users/{id}/role} (ADMIN). */
public record RoleChangeRequest(@NotNull @Schema(example = "EMPLOYEE") Role role) {
}
