package com.bank.management.auth.signup;

import com.bank.management.auth.crypto.NationalIdCipher;
import com.bank.management.auth.session.IssuedSession;
import com.bank.management.auth.session.SessionService;
import com.bank.management.auth.user.Language;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserDuplicates;
import com.bank.management.auth.user.UserRepository;
import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.core.mask.Mask;
import com.bank.management.common.web.outbox.OutboxService;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates a customer account (DESIGN §7, task 3.3).
 *
 * <p><b>Two layers against duplicates.</b> First a friendly check ({@code existsBy...}) that
 * gives a clear 409 in the normal case. But two signups with the same email at the same moment
 * can both pass that check. The real guard is the UNIQUE index in MySQL: the second insert fails,
 * and we turn that error into the same 409. Without the second layer the race would end in a 500.
 *
 * <p>The user row and the {@code user.registered} outbox row are saved in one transaction: either
 * the user exists and the event will be published, or neither happened (§5.4).
 */
@Service
public class SignupService {
    private static final Logger LOGGER = LoggerFactory.getLogger(SignupService.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final NationalIdCipher nationalIdCipher;
    private final OutboxService outboxService;
    private final SessionService sessionService;
    private final Clock clock;

    public SignupService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            NationalIdCipher nationalIdCipher,
            OutboxService outboxService,
            SessionService sessionService,
            Clock clock) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.nationalIdCipher = nationalIdCipher;
        this.outboxService = outboxService;
        this.sessionService = sessionService;
        this.clock = clock;
    }

    @Transactional
    public IssuedSession signup(SignupRequest request) {
        // Normalize first, so " Amina@Example.com " and "amina@example.com" are the same email.
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String phone = request.phone().trim();
        byte[] nationalIdHmac = nationalIdCipher.fingerprint(request.nationalId());

        if (userRepository.existsByEmail(email)) {
            throw UserDuplicates.of("email");
        }
        if (userRepository.existsByPhone(phone)) {
            throw UserDuplicates.of("phone");
        }
        if (userRepository.existsByNationalIdHmac(nationalIdHmac)) {
            throw UserDuplicates.of("nationalId");
        }

        Instant now = clock.instant();
        User user = User.newCustomer(
                request.firstName().trim(),
                request.lastName().trim(),
                email,
                passwordEncoder.encode(request.password()),
                phone,
                nationalIdCipher.encrypt(request.nationalId()),
                nationalIdHmac,
                request.dateOfBirth(),
                request.language() == null ? Language.FR : request.language(),
                now);

        try {
            // saveAndFlush, not save: send the INSERT now, so a UNIQUE violation surfaces here
            // (where we can name the field) and not later at commit time.
            user = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw UserDuplicates.fromConstraint(e);
        }

        outboxService.add(new EventEnvelope<>(
                UUID.randomUUID(),
                "user.registered",
                1,
                now,
                "auth-service",
                "user:" + user.getId(),
                user.getVersion(),
                new UserRegisteredEvent(
                        user.getId(),
                        user.getEmail(),
                        user.getFirstName(),
                        user.getLanguage().name(),
                        user.getRole().name())));

        LOGGER.info("User registered userId={} email={}", user.getId(), Mask.email(user.getEmail()));

        // Logged in straight away: access token + refresh token, saved in this same transaction.
        return sessionService.start(user);
    }
}
