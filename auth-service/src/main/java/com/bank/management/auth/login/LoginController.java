package com.bank.management.auth.login;

import com.bank.management.auth.session.IssuedSession;
import com.bank.management.auth.session.RefreshCookies;
import com.bank.management.auth.signup.AuthResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /auth/login} (public). 200 with the access token in the body and the refresh token
 * in an httpOnly cookie. If {@code user.mustChangePassword} is true, the token carries
 * {@code pwdChange} and only change-password will work with it (DESIGN §6.1).
 */
@RestController
public class LoginController {
    private final LoginService loginService;
    private final RefreshCookies refreshCookies;

    public LoginController(LoginService loginService, RefreshCookies refreshCookies) {
        this.loginService = loginService;
        this.refreshCookies = refreshCookies;
    }

    @PostMapping("/auth/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        IssuedSession session = loginService.login(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookies.forSession(session).toString())
                .body(session.body());
    }
}
