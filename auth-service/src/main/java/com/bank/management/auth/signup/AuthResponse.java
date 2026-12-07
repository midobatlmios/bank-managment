package com.bank.management.auth.signup;

import com.bank.management.auth.jwt.AccessToken;
import com.bank.management.auth.user.User;
import java.time.Instant;

/**
 * What signup (and, from task 3.4, login) returns: the access token and who it belongs to.
 * The refresh token never appears here: it travels only in the httpOnly cookie (3.4/3.5).
 */
public record AuthResponse(
        String accessToken,
        String tokenType,
        Instant expiresAt,
        UserResponse user) {

    public static AuthResponse of(AccessToken token, User user) {
        return new AuthResponse(token.value(), "Bearer", token.expiresAt(), UserResponse.from(user));
    }

    /** The user's own view. No password hash, no national ID, no internal lockout counters. */
    public record UserResponse(
            long id,
            String email,
            String firstName,
            String lastName,
            String role,
            String kycStatus,
            String language,
            boolean mustChangePassword) {

        static UserResponse from(User user) {
            return new UserResponse(
                    user.getId(),
                    user.getEmail(),
                    user.getFirstName(),
                    user.getLastName(),
                    user.getRole().name(),
                    user.getKycStatus().name(),
                    user.getLanguage().name(),
                    user.isMustChangePassword());
        }
    }
}
