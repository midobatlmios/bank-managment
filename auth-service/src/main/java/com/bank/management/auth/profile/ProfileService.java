package com.bank.management.auth.profile;

import com.bank.management.auth.crypto.NationalIdCipher;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserDuplicates;
import com.bank.management.auth.user.UserRepository;
import com.bank.management.common.core.error.ConflictException;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.outbox.OutboxService;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The logged-in user's own profile (DESIGN §7). The user id always comes from the access token,
 * never from the URL or the body, so nobody can read or edit someone else's profile here.
 */
@Service
public class ProfileService {
    private final UserRepository userRepository;
    private final NationalIdCipher nationalIdCipher;
    private final OutboxService outboxService;
    private final Clock clock;

    public ProfileService(
            UserRepository userRepository,
            NationalIdCipher nationalIdCipher,
            OutboxService outboxService,
            Clock clock) {
        this.userRepository = userRepository;
        this.nationalIdCipher = nationalIdCipher;
        this.outboxService = outboxService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ProfileResponse get(long userId) {
        return toResponse(load(userId));
    }

    /**
     * Updates the editable fields. Publishes {@code user.updated} in the same transaction, and only
     * if something really changed: a PUT with the same values is a no-op and sends no event.
     */
    @Transactional
    public ProfileResponse update(long userId, UpdateProfileRequest request) {
        User user = load(userId);
        String phone = request.phone().trim();
        if (userRepository.existsByPhoneAndIdNot(phone, userId)) {
            throw UserDuplicates.of("phone");
        }

        Instant now = clock.instant();
        boolean changed = user.updateProfile(
                request.firstName().trim(),
                request.lastName().trim(),
                request.dateOfBirth(),
                phone,
                request.language(),
                now);
        if (!changed) {
            return toResponse(user);
        }

        try {
            // Flush now: a UNIQUE clash on the phone, or a concurrent edit (@Version), shows up
            // here where we can answer 409, not later at commit time as a 500.
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw UserDuplicates.fromConstraint(e);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new ConflictException("The profile was changed at the same time. Reload it and try again");
        }

        outboxService.add(new EventEnvelope<>(
                UUID.randomUUID(),
                "user.updated",
                1,
                now,
                "auth-service",
                "user:" + user.getId(),
                user.getVersion(),
                new UserUpdatedEvent(user.getId(), user.getEmail(), user.getFirstName(), user.getLanguage().name())));
        return toResponse(user);
    }

    private User load(long userId) {
        // A valid token for a user that no longer exists: answer as for any unknown resource.
        return userRepository.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
    }

    private ProfileResponse toResponse(User user) {
        return ProfileResponse.from(user, nationalIdCipher.masked(user.getNationalIdEnc()));
    }
}
