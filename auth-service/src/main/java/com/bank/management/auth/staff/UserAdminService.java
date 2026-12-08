package com.bank.management.auth.staff;

import com.bank.management.auth.crypto.NationalIdCipher;
import com.bank.management.auth.profile.UserUpdatedEvent;
import com.bank.management.auth.session.RefreshTokenRepository;
import com.bank.management.auth.signup.UserRegisteredEvent;
import com.bank.management.auth.user.Language;
import com.bank.management.auth.user.Role;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserDuplicates;
import com.bank.management.auth.user.UserEvents;
import com.bank.management.auth.user.UserRepository;
import com.bank.management.auth.user.UserStatus;
import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ConflictException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.core.mask.Mask;
import com.bank.management.common.web.audit.AuditService;
import com.bank.management.common.web.page.PageResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What staff do with user accounts (DESIGN §7). Who may call what is decided in
 * SecurityConfiguration; this class holds the business rules.
 *
 * <p>Every action that changes something writes, in the <b>same transaction</b>:
 * the change, an {@code audit_log} row (who did what to whom, §5.7), and an outbox event when the
 * event catalogue (§11) has one. All three are saved or none: an audit row can't describe a
 * change that was rolled back, and an event can't announce one.
 *
 * <p>"Not on yourself" (role, lock): an admin who could change their own role or lock themselves
 * could also lock out the last admin by mistake, and self-promotion is the classic abuse.
 */
@Service
public class UserAdminService {
    private final UserRepository userRepository;
    private final UserSearchRepository userSearchRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final TemporaryPasswords temporaryPasswords;
    private final NationalIdCipher nationalIdCipher;
    private final AuditService auditService;
    private final UserEvents userEvents;
    private final Clock clock;

    public UserAdminService(
            UserRepository userRepository,
            UserSearchRepository userSearchRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            TemporaryPasswords temporaryPasswords,
            NationalIdCipher nationalIdCipher,
            AuditService auditService,
            UserEvents userEvents,
            Clock clock) {
        this.userRepository = userRepository;
        this.userSearchRepository = userSearchRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.temporaryPasswords = temporaryPasswords;
        this.nationalIdCipher = nationalIdCipher;
        this.auditService = auditService;
        this.userEvents = userEvents;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- read

    @Transactional(readOnly = true)
    public StaffUserView view(long userId) {
        return toView(load(userId));
    }

    @Transactional(readOnly = true)
    public PageResponse<UserSearchResult> search(UserSearchRequest request) {
        Sort sort = Sort.by(
                request.direction() == null ? Sort.Direction.DESC : request.direction(),
                request.sortBy() == null ? "createdAt" : request.sortBy());
        PageRequest page = PageRequest.of(
                request.page() == null ? 0 : request.page(),
                request.size() == null ? 20 : request.size(),
                sort.and(Sort.by("id"))); // a tie-breaker, so paging is stable
        return PageResponse.from(
                userSearchRepository.search(
                        likePattern(request.query()), request.role(), request.status(), request.kycStatus(), page),
                result -> result);
    }

    // ---------------------------------------------------------------- KYC

    @Transactional
    public StaffUserView decideKyc(long actorId, long userId, KycDecisionRequest request) {
        User user = load(userId);
        Instant now = clock.instant();
        String previous = user.getKycStatus().name();
        user.decideKyc(request.status(), request.cleanNote(), actorId, now);
        flush(user);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("from", previous);
        details.put("to", request.decision());
        if (request.cleanNote() != null) {
            details.put("note", request.cleanNote());
        }
        auditService.record("KYC_DECISION", "USER", Long.toString(userId), details);
        userEvents.publish("user.kyc-changed", user,
                new UserKycChangedEvent(user.getId(), user.getKycStatus().name(), user.getKycNote()), now);
        return toView(user);
    }

    // ---------------------------------------------------------------- role

    /**
     * The change reaches the user's access token at their next refresh, at most 10 minutes later
     * (§6.1, accepted trade-off). {@code user.updated} tells notification-service the new role, so
     * it knows who gets staff notifications (§7).
     */
    @Transactional
    public StaffUserView changeRole(long actorId, long userId, Role newRole) {
        refuseSelf(actorId, userId, "You can't change your own role");
        User user = load(userId);
        Instant now = clock.instant();
        Role old = user.changeRole(newRole, now);
        flush(user);
        auditService.record("ROLE_CHANGE", "USER", Long.toString(userId), Map.of("from", old.name(), "to", newRole.name()));
        userEvents.publish("user.updated", user, UserUpdatedEvent.from(user), now);
        return toView(user);
    }

    // ---------------------------------------------------------------- lock / unlock

    /**
     * Locks the user and revokes every refresh token they have, on every device: no new access
     * token can be made. A token already issued keeps working until it expires (at most 10 min,
     * §6.1 accepted trade-off).
     */
    @Transactional
    public StaffUserView lock(long actorId, long userId) {
        refuseSelf(actorId, userId, "You can't lock your own account");
        User user = load(userId);
        Instant now = clock.instant();
        user.lock(now);
        flush(user);
        int revoked = refreshTokenRepository.revokeAllForUser(userId, now);

        auditService.record("USER_LOCK", "USER", Long.toString(userId), Map.of("sessionsRevoked", revoked));
        userEvents.publish("user.status-changed", user,
                new UserStatusChangedEvent(userId, UserStatus.ACTIVE.name(), UserStatus.LOCKED.name()), now);
        return toView(user);
    }

    /** Ends an admin lock and any wrong-password lockout. An event only when the status changed. */
    @Transactional
    public StaffUserView unlock(long actorId, long userId) {
        refuseSelf(actorId, userId, "You can't unlock your own account");
        User user = load(userId);
        Instant now = clock.instant();
        UserStatus old = user.unlock(now);
        flush(user);

        auditService.record("USER_UNLOCK", "USER", Long.toString(userId),
                Map.of("from", old.name(), "to", user.getStatus().name()));
        if (old != user.getStatus()) {
            userEvents.publish("user.status-changed", user,
                    new UserStatusChangedEvent(userId, old.name(), user.getStatus().name()), now);
        }
        return toView(user);
    }

    // ---------------------------------------------------------------- staff creation

    @Transactional
    public CreateStaffResponse createStaff(CreateStaffRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmail(email)) {
            throw UserDuplicates.of("email");
        }
        Instant now = clock.instant();
        String temporaryPassword = temporaryPasswords.generate();
        User user = User.newStaff(
                request.firstName().trim(),
                request.lastName().trim(),
                email,
                passwordEncoder.encode(temporaryPassword),
                Role.valueOf(request.role()),
                request.language() == null ? Language.FR : request.language(),
                now);
        try {
            user = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw UserDuplicates.fromConstraint(e);
        }

        auditService.record("STAFF_CREATED", "USER", Long.toString(user.getId()),
                Map.of("role", user.getRole().name(), "email", Mask.email(email)));
        // Like a signup (§7): notification-service sends the welcome email.
        userEvents.publish("user.registered", user, new UserRegisteredEvent(
                user.getId(), user.getEmail(), user.getFirstName(), user.getLanguage().name(), user.getRole().name()), now);
        return new CreateStaffResponse(toView(user), temporaryPassword);
    }

    // ---------------------------------------------------------------- helpers

    private User load(long userId) {
        return userRepository.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
    }

    /** Flush now: a concurrent change (@Version) becomes a clean 409, not a 500 at commit. */
    private void flush(User user) {
        try {
            userRepository.saveAndFlush(user);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new ConflictException("This user was changed at the same time. Reload and try again");
        }
    }

    private static void refuseSelf(long actorId, long userId, String message) {
        if (actorId == userId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, message);
        }
    }

    /** {@code %text%} in lower case, with LIKE's own special characters escaped. */
    static String likePattern(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String escape = String.valueOf(UserSearchRepository.ESCAPE);
        String text = query.trim().toLowerCase(Locale.ROOT)
                .replace(escape, escape + escape)
                .replace("%", escape + "%")
                .replace("_", escape + "_");
        return "%" + text + "%";
    }

    private StaffUserView toView(User user) {
        return StaffUserView.from(user, nationalIdCipher.masked(user.getNationalIdEnc()));
    }
}
