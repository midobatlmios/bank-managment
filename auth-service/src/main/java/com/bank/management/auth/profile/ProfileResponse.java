package com.bank.management.auth.profile;

import com.bank.management.auth.user.User;
import java.time.Instant;
import java.time.LocalDate;

/**
 * {@code GET /api/users/me}: the user's own profile. The national ID is shown masked
 * ({@code ******56}): enough to recognise it, useless if a screenshot leaks. No password hash,
 * no lockout counters, no internal review fields except the note explaining a KYC rejection.
 */
public record ProfileResponse(
        long id,
        String email,
        String firstName,
        String lastName,
        String phone,
        LocalDate dateOfBirth,
        String nationalId,
        String language,
        String role,
        String status,
        String kycStatus,
        String kycNote,
        boolean mustChangePassword,
        Instant createdAt) {

    static ProfileResponse from(User user, String maskedNationalId) {
        return new ProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getFirstName(),
                user.getLastName(),
                user.getPhone(),
                user.getDateOfBirth(),
                maskedNationalId,
                user.getLanguage().name(),
                user.getRole().name(),
                user.getStatus().name(),
                user.getKycStatus().name(),
                user.getKycNote(),
                user.isMustChangePassword(),
                user.getCreatedAt());
    }
}
