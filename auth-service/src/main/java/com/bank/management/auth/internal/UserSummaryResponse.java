package com.bank.management.auth.internal;

import com.bank.management.auth.user.User;
import com.bank.management.common.core.mask.Mask;

/**
 * What another service may know about a user (DESIGN §7): enough for the ledger to decide "may this
 * person open an account?" and to show "Yassine A.". No email, phone or national ID: data that
 * isn't sent can't leak from the other side.
 */
public record UserSummaryResponse(long id, String displayName, String status, String kycStatus) {
    static UserSummaryResponse from(User user) {
        return new UserSummaryResponse(
                user.getId(),
                Mask.personName(user.getFirstName(), user.getLastName()),
                user.getStatus().name(),
                user.getKycStatus().name());
    }
}
