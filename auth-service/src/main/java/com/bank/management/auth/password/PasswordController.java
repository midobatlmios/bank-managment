package com.bank.management.auth.password;

import com.bank.management.auth.session.IssuedSession;
import com.bank.management.auth.session.RefreshCookies;
import com.bank.management.auth.signup.AuthResponse;
import com.bank.management.common.web.security.CurrentUser;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The three password endpoints (DESIGN §7).
 *
 * <ul>
 *   <li>{@code forgot-password} (public): 202, always the same body.</li>
 *   <li>{@code reset-password} (public, the token is the proof): 204. Every session is ended, so
 *       the user logs in again with the new password.</li>
 *   <li>{@code change-password} (any valid access token, even a {@code pwdChange} one): 200 with a
 *       fresh access token and refresh cookie for this device; every other session is ended.</li>
 * </ul>
 */
@RestController
public class PasswordController {
    static final Map<String, String> FORGOT_ANSWER =
            Map.of("message", "If an account exists for this email, a reset link has been sent.");

    private final PasswordService passwordService;
    private final RefreshCookies refreshCookies;

    public PasswordController(PasswordService passwordService, RefreshCookies refreshCookies) {
        this.passwordService = passwordService;
        this.refreshCookies = refreshCookies;
    }

    @PostMapping("/auth/forgot-password")
    public ResponseEntity<Map<String, String>> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        passwordService.requestReset(request.email());
        return ResponseEntity.accepted().body(FORGOT_ANSWER);
    }

    @PostMapping("/auth/reset-password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        passwordService.reset(request.token(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/auth/change-password")
    public ResponseEntity<AuthResponse> changePassword(
            @AuthenticationPrincipal CurrentUser currentUser,
            @Valid @RequestBody ChangePasswordRequest request) {
        IssuedSession session = passwordService.change(
                currentUser.userId(), request.currentPassword(), request.newPassword());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookies.forSession(session).toString())
                .body(session.body());
    }
}
