package com.bank.management.auth.session;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Refresh token settings (DESIGN §6.1), under {@code banking.session}.
 *
 * @param refreshTokenTtl how long a refresh token is valid: 7 days.
 * @param cookieName name of the httpOnly cookie that carries it.
 */
@ConfigurationProperties("banking.session")
public record SessionProperties(
        @DefaultValue("P7D") Duration refreshTokenTtl,
        @DefaultValue("refresh_token") String cookieName) {
}
