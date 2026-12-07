package com.bank.management.auth.login;

import com.bank.management.auth.session.IssuedSession;
import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import org.springframework.stereotype.Service;

/**
 * {@code POST /auth/login} logic: runs one {@link LoginAttempt} (which commits), then turns a
 * failure into the error the client sees. See {@link LoginOutcome} for why it's split in two.
 *
 * <p>Unknown email and wrong password give the <b>same</b> 401 and message, so the answer never
 * says whether an account exists.
 */
@Service
public class LoginService {
    private final LoginAttempt loginAttempt;

    public LoginService(LoginAttempt loginAttempt) {
        this.loginAttempt = loginAttempt;
    }

    public IssuedSession login(LoginRequest request) {
        LoginOutcome outcome = loginAttempt.attempt(request.email(), request.password());
        // Java 17: no pattern-matching switch yet (that's Java 21), so plain instanceof checks.
        if (outcome instanceof LoginOutcome.Success success) {
            return success.session();
        }
        if (outcome instanceof LoginOutcome.TemporarilyLocked) {
            throw new BusinessException(ErrorCode.ACCOUNT_LOCKED, "Too many failed logins. Try again in 15 minutes");
        }
        if (outcome instanceof LoginOutcome.NotActive) {
            throw new BusinessException(ErrorCode.ACCOUNT_LOCKED, "This account is locked");
        }
        throw new BusinessException(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password");
    }
}
