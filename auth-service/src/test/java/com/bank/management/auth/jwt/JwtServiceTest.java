package com.bank.management.auth.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 3.2 "done when": a token from {@link JwtService} is decoded with the public key that the
 * JWKS endpoint publishes. That is exactly what the gateway and the other services will do.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class JwtServiceTest {
    private static final AccessTokenSubject CUSTOMER =
            new AccessTokenSubject(15, "amina@example.com", Set.of("CUSTOMER"), false);

    @Autowired
    private JwtService jwtService;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void issuedTokenDecodesWithThePublicKeyFromJwks() throws Exception {
        AccessToken token = jwtService.issueAccessToken(CUSTOMER);

        // Like a resource server: read the kid from the token header, find that key in the JWKS.
        String kid = JWSObject.parse(token.value()).getHeader().getKeyID();
        RSAKey publicKey = (RSAKey) publishedJwks().getKeyByKeyId(kid);
        assertThat(publicKey).as("JWKS has the key named by the token's kid").isNotNull();

        Jwt jwt = decoderFor(publicKey).decode(token.value());

        assertThat(jwt.getHeaders()).containsEntry("alg", "RS256").containsEntry("kid", kid);
        assertThat(jwt.getSubject()).isEqualTo("15");
        assertThat(jwt.getClaimAsString("email")).isEqualTo("amina@example.com");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("CUSTOMER");
        assertThat(jwt.getId()).isNotBlank();
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(10));
        assertThat(jwt.getExpiresAt()).isEqualTo(token.expiresAt());
        assertThat(jwt.hasClaim("pwdChange")).isFalse();
    }

    @Test
    void temporaryPasswordAddsThePwdChangeClaim() throws Exception {
        AccessTokenSubject staff = new AccessTokenSubject(3, "staff@example.com", Set.of("EMPLOYEE"), true);

        Jwt jwt = decoderFor(onlyPublishedKey()).decode(jwtService.issueAccessToken(staff).value());

        assertThat(jwt.getClaimAsBoolean("pwdChange")).isTrue();
    }

    @Test
    void everyTokenGetsItsOwnJti() {
        JwtDecoder decoder = decoderFor(onlyPublishedKeyUnchecked());

        String first = decoder.decode(jwtService.issueAccessToken(CUSTOMER).value()).getId();
        String second = decoder.decode(jwtService.issueAccessToken(CUSTOMER).value()).getId();

        assertThat(first).isNotEqualTo(second);
    }

    /** The JWKS must never leak the private key: no d, p, q, dp, dq, qi. */
    @Test
    void jwksPublishesOnlyThePublicPart() throws Exception {
        String body = mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Map<String, Object> key = JWKSet.parse(body).getKeys().get(0).toJSONObject();

        assertThat(key).containsKeys("kty", "n", "e", "kid", "use", "alg");
        assertThat(key).doesNotContainKeys("d", "p", "q", "dp", "dq", "qi");
        assertThat(key).containsEntry("alg", "RS256").containsEntry("use", "sig");
    }

    /** A token signed by any other key (a forger's) is refused by the published key. */
    @Test
    void tokenSignedByAnotherKeyIsRejected() throws Exception {
        RSAKey attackerKey = RsaKeys.generate();
        String forged = new JwtService(
                new org.springframework.security.oauth2.jwt.NimbusJwtEncoder(
                        new com.nimbusds.jose.jwk.source.ImmutableJWKSet<>(new JWKSet(attackerKey))),
                attackerKey,
                new JwtProperties(null, Duration.ofMinutes(10), true),
                java.time.Clock.systemUTC())
                .issueAccessToken(CUSTOMER).value();

        assertThatThrownBy(() -> decoderFor(onlyPublishedKey()).decode(forged))
                .isInstanceOf(JwtException.class);
    }

    private JWKSet publishedJwks() throws Exception {
        String body = mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JWKSet.parse(body);
    }

    private RSAKey onlyPublishedKey() throws Exception {
        return (RSAKey) publishedJwks().getKeys().get(0);
    }

    private RSAKey onlyPublishedKeyUnchecked() {
        try {
            return onlyPublishedKey();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static JwtDecoder decoderFor(RSAKey publicKey) {
        try {
            return NimbusJwtDecoder.withPublicKey(publicKey.toRSAPublicKey()).build();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
