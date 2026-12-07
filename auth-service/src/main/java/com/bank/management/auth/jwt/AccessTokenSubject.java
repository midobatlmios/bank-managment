package com.bank.management.auth.jwt;

import java.util.Objects;
import java.util.Set;

/**
 * Who the access token is for: everything {@link JwtService} needs, without depending on the
 * {@code User} entity (it arrives in task 3.3).
 *
 * @param mustChangePassword true while the user still has a temporary password: the token then
 *     carries {@code pwdChange: true} (DESIGN §6.1).
 */
public record AccessTokenSubject(long userId, String email, Set<String> roles, boolean mustChangePassword) {
    public AccessTokenSubject {
        Objects.requireNonNull(email, "email");
        roles = Set.copyOf(roles);
    }
}
