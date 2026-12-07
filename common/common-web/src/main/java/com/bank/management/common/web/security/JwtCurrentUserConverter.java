package com.bank.management.common.web.security;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/**
 * Turns a validated access token into the logged-in user (DESIGN §6.1). Shared by every service,
 * so "who is this and what may they do" is decided the same way everywhere.
 *
 * <ul>
 *   <li>Principal = {@link CurrentUser}: {@code sub} as the user id, {@code roles} as the roles.
 *       It's the same principal the rest of the code (AuditService, controllers) already uses.</li>
 *   <li>Each role becomes the authority {@code ROLE_<role>}, which is what {@code hasRole('ADMIN')}
 *       looks for.</li>
 *   <li><b>{@code pwdChange: true} → no roles at all.</b> The user still has to replace a temporary
 *       password. The token is valid (they are who they say), but every endpoint that needs a
 *       role refuses it with 403. Only change-password, which just needs a valid token, works.</li>
 * </ul>
 *
 * <p>The signature and expiry were already checked by the resource server before this runs.
 */
public class JwtCurrentUserConverter implements Converter<Jwt, AbstractAuthenticationToken> {
    public static final String ROLES_CLAIM = "roles";
    public static final String PASSWORD_CHANGE_CLAIM = "pwdChange";

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        long userId;
        try {
            userId = Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException | NullPointerException e) {
            throw new InvalidBearerTokenException("The token subject is not a user id");
        }

        Set<String> roles = mustChangePassword(jwt) ? Set.of() : roles(jwt);
        return new CurrentUserAuthentication(new CurrentUser(userId, roles), jwt);
    }

    private static boolean mustChangePassword(Jwt jwt) {
        return Boolean.TRUE.equals(jwt.getClaimAsBoolean(PASSWORD_CHANGE_CLAIM));
    }

    private static Set<String> roles(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList(ROLES_CLAIM);
        return roles == null ? Set.of() : Set.copyOf(roles);
    }

    /** The Authentication put in the security context: principal = CurrentUser, credentials = the token. */
    public static final class CurrentUserAuthentication extends AbstractAuthenticationToken {
        private final CurrentUser currentUser;
        private final Jwt jwt;

        CurrentUserAuthentication(CurrentUser currentUser, Jwt jwt) {
            super(authorities(currentUser));
            this.currentUser = currentUser;
            this.jwt = jwt;
            setAuthenticated(true);
        }

        private static Collection<GrantedAuthority> authorities(CurrentUser user) {
            return user.roles().stream()
                    .map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role))
                    .collect(Collectors.toUnmodifiableSet());
        }

        @Override
        public CurrentUser getPrincipal() {
            return currentUser;
        }

        @Override
        public Jwt getCredentials() {
            return jwt;
        }

        @Override
        public String getName() {
            return Long.toString(currentUser.userId());
        }

        /** True when the token is limited to change-password (DESIGN §6.1). */
        public boolean mustChangePassword() {
            return JwtCurrentUserConverter.mustChangePassword(jwt);
        }
    }
}
