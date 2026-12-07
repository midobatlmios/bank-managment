package com.bank.management.auth.login;

import com.bank.management.auth.crypto.BcryptLimit;
import com.bank.management.auth.session.SessionService;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserRepository;
import com.bank.management.auth.user.UserStatus;
import com.bank.management.common.core.mask.Mask;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * One login attempt, in one transaction (DESIGN §6.4, task 3.4). The order of the checks matters:
 *
 * <ol>
 *   <li><b>Unknown email</b>: still run BCrypt once, against a dummy hash, then answer
 *       "invalid credentials". Without that, an unknown email answers in 1 ms and a known one in
 *       250 ms (BCrypt), and the timing alone tells an attacker which emails have an account.</li>
 *   <li><b>Lockout running</b>: refuse <i>before</i> checking the password, and don't count it.
 *       If we checked the password first, "locked" vs "invalid" would tell an attacker when a
 *       guess was right, so the lockout would stop nothing.</li>
 *   <li><b>Wrong password</b>: count it; the 5th in a row locks the account for 15 minutes.</li>
 *   <li><b>Right password, status LOCKED/DISABLED</b> (set by an admin): refuse. Checked after
 *       the password, so only the real owner learns that the account is blocked.</li>
 *   <li><b>Success</b>: reset the counter, save {@code last_login_at}, start a session.</li>
 * </ol>
 *
 * <p>The user row is read with {@code FOR UPDATE} (see {@link UserRepository#findByEmailForUpdate}),
 * so parallel guesses on one account are counted one after the other. BCrypt runs while the row
 * is locked: that slows down only logins to that same account, which is fine.
 */
@Component
class LoginAttempt {
    static final int MAX_FAILED_ATTEMPTS = 5;
    static final Duration LOCKOUT = Duration.ofMinutes(15);

    private static final Logger LOGGER = LoggerFactory.getLogger(LoginAttempt.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SessionService sessionService;
    private final Clock clock;
    /** A real BCrypt hash of a random value nobody knows, used for unknown emails. */
    private final String dummyHash;

    LoginAttempt(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            SessionService sessionService,
            Clock clock) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.sessionService = sessionService;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public LoginOutcome attempt(String rawEmail, String password) {
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        Instant now = clock.instant();

        Optional<User> found = userRepository.findByEmailForUpdate(email);
        if (found.isEmpty()) {
            passwordMatches(password, dummyHash); // same time as a real check; result ignored
            LOGGER.info("Login failed: unknown email={}", Mask.email(email));
            return new LoginOutcome.InvalidCredentials();
        }
        User user = found.get();

        if (user.isTemporarilyLocked(now)) {
            LOGGER.info("Login refused: lockout running userId={}", user.getId());
            return new LoginOutcome.TemporarilyLocked();
        }

        if (!passwordMatches(password, user.getPasswordHash())) {
            boolean lockedNow = user.recordFailedLogin(now, MAX_FAILED_ATTEMPTS, LOCKOUT);
            if (lockedNow) {
                LOGGER.warn("Account locked for {} after {} failed logins userId={}",
                        LOCKOUT, MAX_FAILED_ATTEMPTS, user.getId());
            } else {
                LOGGER.info("Login failed: wrong password userId={} failures={}",
                        user.getId(), user.getFailedLoginAttempts());
            }
            return new LoginOutcome.InvalidCredentials();
        }

        if (user.getStatus() != UserStatus.ACTIVE) {
            LOGGER.info("Login refused: status={} userId={}", user.getStatus(), user.getId());
            return new LoginOutcome.NotActive();
        }

        user.recordSuccessfulLogin(now);
        LOGGER.info("Login succeeded userId={}", user.getId());
        return new LoginOutcome.Success(sessionService.start(user));
    }

    /** Longer than BCrypt can read: it can't be the password (signup refuses such passwords). */
    private boolean passwordMatches(String password, String hash) {
        if (!BcryptLimit.fits(password)) {
            passwordEncoder.matches("", hash); // keep the timing the same
            return false;
        }
        return passwordEncoder.matches(password, hash);
    }
}
