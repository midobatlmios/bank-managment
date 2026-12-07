package com.bank.management.auth.staff;

import com.bank.management.auth.user.KycStatus;
import com.bank.management.auth.user.Role;
import com.bank.management.auth.user.UserStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Sort;

/**
 * Body of {@code POST /api/users/search} (EMPLOYEE, ADMIN). Every filter is optional; they combine
 * with AND. {@code query} looks for the text inside email, first name, last name or phone.
 *
 * <p>Like the ledger's account search, {@code sortBy} only accepts known fields: a client's text
 * never goes straight into ORDER BY.
 */
public record UserSearchRequest(
        @Size(min = 2, max = 100) @Schema(example = "benali") String query,
        @Schema(example = "CUSTOMER") Role role,
        @Schema(example = "ACTIVE") UserStatus status,
        @Schema(example = "PENDING") KycStatus kycStatus,
        @Min(0) @Schema(example = "0") Integer page,
        @Min(1) @Max(100) @Schema(example = "20") Integer size,
        @Pattern(regexp = "createdAt|email|lastName", message = "must be one of createdAt, email, lastName")
        @Schema(example = "createdAt") String sortBy,
        @Schema(example = "DESC") Sort.Direction direction) {
}
