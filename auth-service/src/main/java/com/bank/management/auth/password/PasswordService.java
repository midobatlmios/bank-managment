package com.bank.management.auth.password;

import com.bank.management.auth.crypto.BcryptLimit;
import com.bank.management.auth.session.IssuedSession;
import com.bank.management.auth.session.RefreshTokenRepository;
import com.bank.management.auth.session.SessionService;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserEvents;
import com.bank.management.auth.user.UserRepository;
import com.bank.management.auth.user.UserStatus;
import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.InvalidFieldException;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.core.mask.Mask;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Forgot, reset and change password (DESIGN §6.4, §7, task 3.8).
 *
 * <p>After every new password: all refresh tokens of the user are revoked (every device must log
 * in again), older reset links stop working, and {@code user.password-changed} goes to the outbox
 * so the user is told about it.
 */
@Service
public class PasswordService {
    static final Duration RESET_LINK_TTL = Duration.ofMinutes(30);
    private static final Logger LOGGER = LoggerFactory.getLogger(PasswordService.class);
    private static final int TOKEN_BYTES = 32;

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository resetTokenRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final SessionService sessionService;
    private final PasswordEncoder passwordEncoder;
    private final ResetEmailSender emailSender;
    private final Executor mailExecutor;
    private final UserEvents userEvents;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final String resetUrl;
    private final SecureRandom random = new SecureRandom();

    public PasswordService(
            UserRepository userRepository,
            PasswordResetTokenRepository resetTokenRepository,
            RefreshTokenRepository refreshTokenRepository,
            SessionService sessionService,
            PasswordEncoder passwordEncoder,
            ResetEmailSender emailSender,
            @Qualifier("resetMailExecutor") Executor mailExecutor,
            UserEvents userEvents,
            PlatformTransactionManager transactionManager,
            Clock clock,
            @Value("${banking.mail.reset-url}") String resetUrl) {
        this.userRepository = userRepository;
        this.resetTokenRepository = resetTokenRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.sessionService = sessionService;
        this.passwordEncoder = passwordEncoder;
        this.emailSender = emailSender;
        this.mailExecutor = mailExecutor;
        this.userEvents = userEvents;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.resetUrl = resetUrl;
    }

    // ---------------------------------------------------------------- forgot

    /**
     * {@code POST /auth/forgot-password}. The caller always gets the same answer, whether the email
     * exists or not (no account enumeration, §7). Only an ACTIVE account gets a link.
     *
     * <p>The token is saved and committed <i>first</i>, then the email is sent in the background:
     * an email must never carry a link whose token was rolled back, and the answer must not wait
     * for the mail server (see {@link MailConfiguration}).
     */
    public void requestReset(String rawEmail) {
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        Optional<PendingEmail> pending = transaction.execute(status -> createResetToken(email));
        if (pending == null || pending.isEmpty()) {
            LOGGER.info("Password reset asked for an unknown or inactive account email={}", Mask.email(email));
            return;
        }
        PendingEmail mail = pending.get();
        mailExecutor.execute(() -> {
            try {
                emailSender.send(mail.email(), mail.firstName(), mail.user().getLanguage(), mail.link());
                LOGGER.info("Password reset email sent userId={}", mail.user().getId());
            } catch (RuntimeException e) {
                // The user can simply ask again; the error must not reach the HTTP answer.
                LOGGER.error("Password reset email failed userId={} error={}", mail.user().getId(), e.getClass().getName());
            }
        });
    }

    private Optional<PendingEmail> createResetToken(String email) {
        Optional<User> found = userRepository.findByEmail(email);
        if (found.isEmpty() || found.get().getStatus() != UserStatus.ACTIVE) {
            return Optional.empty();
        }
        User user = found.get();
        Instant now = clock.instant();
        String raw = newRandomToken();
        resetTokenRepository.save(new PasswordResetToken(
                user.getId(), SessionService.hash(raw), now.plus(RESET_LINK_TTL), now));
        return Optional.of(new PendingEmail(user, user.getEmail(), user.getFirstName(), resetUrl + "?token=" + raw));
    }

    // ---------------------------------------------------------------- reset

    /**
     * {@code POST /auth/reset-password}. Unknown, expired and already used links all get the same
     * error: the answer must not help anyone guess which links exist.
     */
    @Transactional
    public void reset(String rawToken, String newPassword) {
        Instant now = clock.instant();
        PasswordResetToken token = resetTokenRepository.findByTokenHashForUpdate(SessionService.hash(rawToken))
                .filter(found -> found.isUsable(now))
                .orElseThrow(() -> new InvalidFieldException("token", "is invalid or has expired"));
        User user = userRepository.findById(token.getUserId()).orElseThrow();
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_LOCKED, "This account is locked");
        }
        refuseSamePassword(user, newPassword);

        token.markUsed(now);
        applyNewPassword(user, newPassword, now);
        LOGGER.info("Password reset userId={}", user.getId());
    }

    // ---------------------------------------------------------------- change

    /**
     * {@code POST /auth/change-password} (logged in; a {@code pwdChange} token is enough).
     *
     * <p>A wrong current password counts as a failed login, like at login (§6.4): someone who stole
     * an access token must not be able to guess the password behind it without limit. That count
     * must be <b>saved</b> although we answer with an error, hence {@code noRollbackFor}: normally an
     * exception rolls the transaction back, here that one exception keeps it.
     *
     * <p>"Revokes other sessions" (§7): every refresh token is revoked, then a new session starts for
     * this device. The answer carries a fresh access token without {@code pwdChange}, so a new staff
     * member can go on working right away.
     */
    @Transactional(noRollbackFor = WrongCurrentPasswordException.class)
    public IssuedSession change(long userId, String currentPassword, String newPassword) {
        Instant now = clock.instant();
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        if (user.getStatus() != UserStatus.ACTIVE || user.isTemporarilyLocked(now)) {
            throw new BusinessException(ErrorCode.ACCOUNT_LOCKED, "This account is locked");
        }
        if (!matches(currentPassword, user.getPasswordHash())) {
            user.recordFailedLogin(now, 5, Duration.ofMinutes(15));
            throw new WrongCurrentPasswordException();
        }
        refuseSamePassword(user, newPassword);

        applyNewPassword(user, newPassword, now);
        LOGGER.info("Password changed userId={}", user.getId());
        return sessionService.start(user);
    }

    // ---------------------------------------------------------------- shared

    /** §7: the new password must not be the current one. */
    private void refuseSamePassword(User user, String newPassword) {
        if (matches(newPassword, user.getPasswordHash())) {
            throw new InvalidFieldException("newPassword", "must be different from the current password");
        }
    }

    private void applyNewPassword(User user, String newPassword, Instant now) {
        user.setNewPassword(passwordEncoder.encode(newPassword), now);
        userRepository.saveAndFlush(user); // flush before the bulk updates below clear the session
        int sessions = refreshTokenRepository.revokeAllForUser(user.getId(), now);
        resetTokenRepository.useUpAllForUser(user.getId(), now);
        userEvents.publish("user.password-changed", user, new UserPasswordChangedEvent(user.getId()), now);
        LOGGER.info("Sessions revoked after password change userId={} count={}", user.getId(), sessions);
    }

    private boolean matches(String password, String hash) {
        return BcryptLimit.fits(password) && passwordEncoder.matches(password, hash);
    }

    private String newRandomToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private record PendingEmail(User user, String email, String firstName, String link) {
    }

    /** 400 naming {@code currentPassword}; its own class so {@code noRollbackFor} can single it out. */
    static final class WrongCurrentPasswordException extends InvalidFieldException {
        WrongCurrentPasswordException() {
            super("currentPassword", "is wrong");
        }
    }
}
