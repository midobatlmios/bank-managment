package com.bank.management.auth.session;

import java.time.Duration;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Builds the refresh token cookie (DESIGN §6.1). Each attribute closes one door:
 *
 * <ul>
 *   <li>{@code HttpOnly}: JavaScript can't read it, so an XSS bug in the frontend can't steal it.</li>
 *   <li>{@code Secure}: only sent over HTTPS (browsers make an exception for localhost).</li>
 *   <li>{@code SameSite=Strict}: never sent when another site triggers the request, which is the
 *       CSRF protection for {@code /auth/refresh} and {@code /auth/logout}.</li>
 *   <li>{@code Path=/auth}: only sent to the auth endpoints, not with every API call.</li>
 * </ul>
 *
 * <p>{@code Max-Age} is the refresh token's lifetime (7 days), the same as its {@code expires_at}:
 * the cookie is always built right after the token. Computing it as "expires_at minus now" made it
 * one second short whenever the clock ticked in between.
 */
@Component
public class RefreshCookies {
    private final SessionProperties properties;

    public RefreshCookies(SessionProperties properties) {
        this.properties = properties;
    }

    public ResponseCookie forSession(IssuedSession session) {
        return base(session.refreshToken()).maxAge(properties.refreshTokenTtl()).build();
    }

    /**
     * Tells the browser to delete the cookie: same name and path (or the browser treats it as a
     * different cookie), empty value, {@code Max-Age=0}.
     */
    public ResponseCookie cleared() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(properties.cookieName(), value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Strict")
                .path("/auth");
    }
}
