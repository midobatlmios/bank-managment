package com.bank.management.ledger.test;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Plays auth-service in the ledger's tests: makes real RS256 access tokens with the same claims
 * (DESIGN §6.1), signed by a key pair that only exists in memory for this test run. So the tests go
 * through the real signature, expiry and role checks, and auth-service doesn't need to run.
 *
 * <p>Uses the real time, not {@link TestClock}: a test that pins the ledger's clock to next year is
 * testing a business rule, and must not suddenly find itself logged out.
 */
public final class TestTokens {
    /** auth-service's key, as far as the ledger's tests are concerned. */
    public static final RSAKey KEY = newKey("test-key");

    private static final Duration TTL = Duration.ofMinutes(10);

    private TestTokens() {
    }

    public static String valid(long userId, String... roles) {
        return sign(KEY, claims(userId, Instant.now(), roles).build());
    }

    /** Issued 20 minutes ago: past its 10 minutes and Spring's 60 s clock-skew allowance. */
    public static String expired(long userId, String... roles) {
        return sign(KEY, claims(userId, Instant.now().minus(Duration.ofMinutes(20)), roles).build());
    }

    /** A user who still has a temporary password. */
    public static String mustChangePassword(long userId, String... roles) {
        return sign(KEY, claims(userId, Instant.now(), roles).claim("pwdChange", true).build());
    }

    public static String signedBy(RSAKey key, long userId, String... roles) {
        return sign(key, claims(userId, Instant.now(), roles).build());
    }

    public static RSAKey newKey(String keyId) {
        try {
            return new RSAKeyGenerator(2048).keyID(keyId).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    public static JWTClaimsSet.Builder claims(long userId, Instant issuedAt, String... roles) {
        return new JWTClaimsSet.Builder()
                .subject(Long.toString(userId))
                .claim("email", "user" + userId + "@example.com")
                .claim("roles", List.of(roles))
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(issuedAt.plus(TTL)))
                .jwtID(UUID.randomUUID().toString());
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
