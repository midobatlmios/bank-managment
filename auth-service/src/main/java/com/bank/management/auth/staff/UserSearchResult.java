package com.bank.management.auth.staff;

import com.bank.management.auth.user.KycStatus;
import com.bank.management.auth.user.Role;
import com.bank.management.auth.user.UserStatus;
import java.time.Instant;

/** One line of the staff search result: enough to pick the right person. No national ID in lists. */
public record UserSearchResult(
        long id,
        String email,
        String firstName,
        String lastName,
        String phone,
        Role role,
        UserStatus status,
        KycStatus kycStatus,
        Instant createdAt) {
}
