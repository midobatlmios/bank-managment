package com.bank.management.auth.session;

import com.bank.management.auth.jwt.AccessTokenSubject;
import com.bank.management.auth.jwt.JwtService;
import com.bank.management.auth.signup.AuthResponse;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserRepository;
import com.bank.management.auth.user.UserStatus;
import com.bank.management.common.core.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sessions = refresh token families (DESIGN §6.1).
 *
 * <ul>
 *   <li>{@link #start}: signup or login. A new family with its first token.</li>
 *   <li>{@link #rotate}: {@code /auth/refresh}. The token is used up and replaced by a new one in
 *       the <b>same</b> family; the client gets a new access token too.</li>
 *   <li>{@link #logout}: {@code /auth/logout}. The whole family is revoked.</li>
 * </ul>
 *
 * <p><b>Why rotate at all?</b> If a refresh token leaks, the thief and the real user will both try
 * to use it. With rotation, each token works exactly once. So whoever comes second presents a
 * token that is already used up, and that can only mean it was copied. We can't tell who is the
 * thief, so we end the whole family: both are logged out, and the real user just logs in again.
 *
 * <p><b>Refresh token = 256 random bits</b> from {@link SecureRandom}, not a JWT: it only has to be
 * impossible to guess, and the server looks it up anyway. <b>Stored as SHA-256</b>, not BCrypt:
 * BCrypt is slow to protect weak human passwords; a random 256-bit value can't be guessed, and a
 * plain hash can be looked up by its UNIQUE index.
 */
@Service
@EnableConfigurationProperties(SessionProperties.class)
public class SessionService {
    private static final Logger LOGGER = LoggerFactory.getLogger(SessionService.class);
    private static final int TOKEN_BYTES = 32;

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final SessionProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public SessionService(
            RefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository,
            JwtService jwtService,
            SessionProperties properties,
            Clock clock) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.userRepository = userRepository;
        this.jwtService = jwtService;
        this.properties = properties;
        this.clock = clock;
    }

    /** Signup or login: a new family. Runs inside the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public IssuedSession start(User user) {
        Instant now = clock.instant();
        NewToken token = saveNewToken(user.getId(), UUID.randomUUID().toString(), now);
        return issue(user, token);
    }

    /**
     * {@code /auth/refresh}. In order:
     * <ol>
     *   <li>unknown token → 401;</li>
     *   <li>already revoked → <b>reuse</b>: revoke the whole family, 401;</li>
     *   <li>expired → 401 TOKEN_EXPIRED;</li>
     *   <li>user no longer ACTIVE (locked by an admin) → revoke the family, 403;</li>
     *   <li>otherwise: new token in the same family, old one marked "replaced by" it.</li>
     * </ol>
     * The user is read again from the database, so a role change or a temporary password shows
     * up in the next access token, at most 10 minutes later (§6.1).
     */
    @Transactional
    public RefreshOutcome rotate(String rawToken) {
        Instant now = clock.instant();
        Optional<RefreshToken> found = findForUpdate(rawToken);
        if (found.isEmpty()) {
            return rejected(ErrorCode.UNAUTHORIZED, "Invalid refresh token");
        }
        RefreshToken current = found.get();

        if (current.isRevoked()) {
            int revoked = refreshTokenRepository.revokeFamily(current.getFamilyId(), now);
            LOGGER.warn("Refresh token reuse detected: family revoked userId={} familyId={} tokensRevoked={}",
                    current.getUserId(), current.getFamilyId(), revoked);
            return rejected(ErrorCode.UNAUTHORIZED, "Invalid refresh token");
        }
        if (current.isExpired(now)) {
            return rejected(ErrorCode.TOKEN_EXPIRED, "Session expired, please log in again");
        }

        User user = userRepository.findById(current.getUserId()).orElseThrow();
        if (user.getStatus() != UserStatus.ACTIVE) {
            refreshTokenRepository.revokeFamily(current.getFamilyId(), now);
            LOGGER.info("Refresh refused: status={} userId={}", user.getStatus(), user.getId());
            return rejected(ErrorCode.ACCOUNT_LOCKED, "This account is locked");
        }

        NewToken next = saveNewToken(user.getId(), current.getFamilyId(), now);
        current.replaceWith(next.id(), now);
        return new RefreshOutcome.Rotated(issue(user, next));
    }

    /**
     * {@code /auth/logout}: revoke the token's family. Unknown, expired or already revoked tokens
     * are fine: the answer is the same, logout can be repeated safely.
     */
    @Transactional
    public void logout(String rawToken) {
        findForUpdate(rawToken).ifPresent(token -> {
            refreshTokenRepository.revokeFamily(token.getFamilyId(), clock.instant());
            LOGGER.info("Logout userId={} familyId={}", token.getUserId(), token.getFamilyId());
        });
    }

    /** SHA-256 of the token as sent in the cookie: the database is searched with this. */
    public static byte[] hash(String refreshToken) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(refreshToken.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available in the JDK", e);
        }
    }

    private Optional<RefreshToken> findForUpdate(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        return refreshTokenRepository.findByTokenHashForUpdate(hash(rawToken));
    }

    private NewToken saveNewToken(long userId, String familyId, Instant now) {
        String raw = newRandomToken();
        Instant expiresAt = now.plus(properties.refreshTokenTtl());
        RefreshToken saved = refreshTokenRepository.save(new RefreshToken(userId, familyId, hash(raw), expiresAt, now));
        return new NewToken(saved.getId(), raw, expiresAt);
    }

    private IssuedSession issue(User user, NewToken token) {
        AuthResponse body = AuthResponse.of(
                jwtService.issueAccessToken(new AccessTokenSubject(
                        user.getId(),
                        user.getEmail(),
                        Set.of(user.getRole().name()),
                        user.isMustChangePassword())),
                user);
        return new IssuedSession(body, token.raw(), token.expiresAt());
    }

    private String newRandomToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        // URL-safe Base64 without padding: only A-Z a-z 0-9 - _, safe in a cookie as is.
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static RefreshOutcome rejected(ErrorCode code, String message) {
        return new RefreshOutcome.Rejected(code, message);
    }

    private record NewToken(long id, String raw, Instant expiresAt) {
    }
}
