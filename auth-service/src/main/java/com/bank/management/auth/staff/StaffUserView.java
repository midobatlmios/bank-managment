package com.bank.management.auth.staff;

import com.bank.management.auth.user.User;
import java.time.Instant;
import java.time.LocalDate;

/**
 * {@code GET /api/users/{id}}: what staff see about a user. More than the user's own view (KYC
 * review details, lockout state), still no password hash, and the national ID masked: staff need
 * to compare it with a document, not to copy it.
 */
public record StaffUserView(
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
        Long kycReviewedBy,
        Instant kycReviewedAt,
        int failedLoginAttempts,
        Instant lockedUntil,
        Instant lastLoginAt,
        boolean mustChangePassword,
        Instant createdAt,
        Instant updatedAt) {

    static StaffUserView from(User user, String maskedNationalId) {
        return new StaffUserView(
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
                user.getKycReviewedBy(),
                user.getKycReviewedAt(),
                user.getFailedLoginAttempts(),
                user.getLockedUntil(),
                user.getLastLoginAt(),
                user.isMustChangePassword(),
                user.getCreatedAt(),
                user.getUpdatedAt());
    }
}
