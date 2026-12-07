package com.bank.management.auth.signup;

import com.bank.management.auth.session.IssuedSession;
import com.bank.management.auth.session.RefreshCookies;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /auth/signup} (public). Creates a CUSTOMER with KYC PENDING and logs them in
 * straight away: access token in the body, refresh token in the httpOnly cookie, like login.
 *
 * <p>Still to come: the per-IP rate limit at the gateway (§6.4).
 */
@RestController
public class SignupController {
    private final SignupService signupService;
    private final RefreshCookies refreshCookies;

    public SignupController(SignupService signupService, RefreshCookies refreshCookies) {
        this.signupService = signupService;
        this.refreshCookies = refreshCookies;
    }

    @PostMapping("/auth/signup")
    public ResponseEntity<AuthResponse> signup(@Valid @RequestBody SignupRequest request) {
        IssuedSession session = signupService.signup(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE, refreshCookies.forSession(session).toString())
                .body(session.body());
    }
}
