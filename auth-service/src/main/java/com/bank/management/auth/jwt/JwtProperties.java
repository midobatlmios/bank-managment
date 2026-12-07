package com.bank.management.auth.jwt;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings for access tokens (DESIGN §6.1), under {@code banking.jwt}.
 *
 * @param privateKeyPath path to the RSA private key (PKCS#8 PEM). Comes from the
 *     {@code JWT_PRIVATE_KEY_PATH} environment variable; the file is never committed.
 * @param accessTokenTtl how long an access token is valid: 10 minutes.
 * @param generateEphemeralKey test profile only: make a fresh key in memory instead of reading a
 *     file, so tests need no key file on disk (and no key ever goes into the repository).
 */
@ConfigurationProperties("banking.jwt")
public record JwtProperties(
        String privateKeyPath,
        @DefaultValue("PT10M") Duration accessTokenTtl,
        @DefaultValue("false") boolean generateEphemeralKey) {
}
