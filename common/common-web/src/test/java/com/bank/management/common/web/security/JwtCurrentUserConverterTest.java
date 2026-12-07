package com.bank.management.common.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

class JwtCurrentUserConverterTest {
    private final JwtCurrentUserConverter converter = new JwtCurrentUserConverter();

    @Test
    void subjectAndRolesBecomeTheCurrentUser() {
        AbstractAuthenticationToken authentication = converter.convert(jwt("15", List.of("CUSTOMER"), null));

        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getPrincipal()).isEqualTo(new CurrentUser(15, java.util.Set.of("CUSTOMER")));
        assertThat(authentication.getName()).isEqualTo("15");
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_CUSTOMER");
    }

    @Test
    void severalRoles() {
        AbstractAuthenticationToken authentication = converter.convert(jwt("1", List.of("EMPLOYEE", "ADMIN"), null));

        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_EMPLOYEE", "ROLE_ADMIN");
    }

    /** A temporary password: the token is valid, but it opens nothing that needs a role. */
    @Test
    void passwordChangeTokenHasNoRoles() {
        var authentication = (JwtCurrentUserConverter.CurrentUserAuthentication)
                converter.convert(jwt("3", List.of("ADMIN"), true));

        assertThat(authentication.getAuthorities()).isEmpty();
        assertThat(authentication.getPrincipal().roles()).isEmpty();
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.mustChangePassword()).isTrue();
    }

    @Test
    void pwdChangeFalseKeepsTheRoles() {
        assertThat(converter.convert(jwt("3", List.of("ADMIN"), false)).getAuthorities()).hasSize(1);
    }

    @Test
    void noRolesClaimMeansNoRoles() {
        assertThat(converter.convert(jwt("3", null, null)).getAuthorities()).isEmpty();
    }

    @Test
    void nonNumericSubjectIsRejected() {
        assertThatThrownBy(() -> converter.convert(jwt("amina", List.of("CUSTOMER"), null)))
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    private static Jwt jwt(String subject, List<String> roles, Boolean pwdChange) {
        Jwt.Builder builder = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(subject)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600));
        if (roles != null) {
            builder.claim("roles", roles);
        }
        if (pwdChange != null) {
            builder.claim("pwdChange", pwdChange);
        }
        return builder.build();
    }
}
