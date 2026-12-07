package com.bank.management.auth.session;

import com.bank.management.auth.signup.AuthResponse;
import com.bank.management.common.core.error.BusinessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /auth/refresh} and {@code POST /auth/logout}. Both read the refresh token only from
 * the httpOnly cookie, never from the body: the frontend's JavaScript never sees it.
 *
 * <p>No access token needed (it is usually expired when you refresh). These two endpoints are
 * public in the security config; the cookie is the credential.
 */
@RestController
public class SessionController {
    private final SessionService sessionService;
    private final RefreshCookies refreshCookies;

    public SessionController(SessionService sessionService, RefreshCookies refreshCookies) {
        this.sessionService = sessionService;
        this.refreshCookies = refreshCookies;
    }

    /** 200 with a new access token and a new refresh cookie. The old cookie value is used up. */
    @PostMapping("/auth/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @CookieValue(name = "${banking.session.cookie-name:refresh_token}", required = false) String refreshToken) {
        // rotate() has committed by the time we get here, so a family revoked for reuse stays revoked.
        RefreshOutcome outcome = sessionService.rotate(refreshToken);
        if (outcome instanceof RefreshOutcome.Rejected rejected) {
            throw new BusinessException(rejected.code(), rejected.message());
        }
        IssuedSession session = ((RefreshOutcome.Rotated) outcome).session();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookies.forSession(session).toString())
                .body(session.body());
    }

    /**
     * 204 and the cookie is deleted, always, even without a valid cookie: logging out twice, or
     * after the session expired, isn't an error, and the answer reveals nothing about the token.
     */
    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = "${banking.session.cookie-name:refresh_token}", required = false) String refreshToken) {
        sessionService.logout(refreshToken);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, refreshCookies.cleared().toString())
                .build();
    }
}
