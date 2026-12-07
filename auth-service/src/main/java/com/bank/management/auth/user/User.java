package com.bank.management.auth.user;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A person who can log in: customer or staff (DESIGN §7, table {@code users}).
 *
 * <p>No public setters: each change goes through a method named after what happens (later
 * tasks add login, lock, KYC decisions...). That keeps the rules in one place.
 *
 * <p>{@code @Version}: two staff members editing the same user at the same time can't silently
 * overwrite each other; the second save fails instead.
 */
@Entity
@Table(name = "users")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "first_name", nullable = false, length = 50)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 50)
    private String lastName;

    @Column(nullable = false, length = 150)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(length = 16)
    private String phone;

    @Column(name = "national_id_enc", length = 255)
    private byte[] nationalIdEnc;

    // BINARY(32), not VARBINARY: the HMAC always has exactly 32 bytes.
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "national_id_hmac", length = 32)
    private byte[] nationalIdHmac;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 2)
    private Language language;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "kyc_status", nullable = false, length = 20)
    private KycStatus kycStatus;

    @Column(name = "kyc_note", length = 500)
    private String kycNote;

    @Column(name = "kyc_reviewed_by")
    private Long kycReviewedBy;

    @Column(name = "kyc_reviewed_at")
    private Instant kycReviewedAt;

    @Column(name = "failed_login_attempts", nullable = false)
    private int failedLoginAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
        // for JPA
    }

    /**
     * A new self-registered customer: role CUSTOMER, status ACTIVE, KYC PENDING (DESIGN §7).
     * The caller has already validated, normalized, hashed and encrypted everything.
     */
    public static User newCustomer(
            String firstName,
            String lastName,
            String email,
            String passwordHash,
            String phone,
            byte[] nationalIdEnc,
            byte[] nationalIdHmac,
            LocalDate dateOfBirth,
            Language language,
            Instant now) {
        User user = new User();
        user.firstName = Objects.requireNonNull(firstName, "firstName");
        user.lastName = Objects.requireNonNull(lastName, "lastName");
        user.email = Objects.requireNonNull(email, "email");
        user.passwordHash = Objects.requireNonNull(passwordHash, "passwordHash");
        user.phone = Objects.requireNonNull(phone, "phone");
        user.nationalIdEnc = Objects.requireNonNull(nationalIdEnc, "nationalIdEnc");
        user.nationalIdHmac = Objects.requireNonNull(nationalIdHmac, "nationalIdHmac");
        user.dateOfBirth = Objects.requireNonNull(dateOfBirth, "dateOfBirth");
        user.language = Objects.requireNonNull(language, "language");
        user.role = Role.CUSTOMER;
        user.status = UserStatus.ACTIVE;
        user.kycStatus = KycStatus.PENDING;
        user.failedLoginAttempts = 0;
        user.mustChangePassword = false;
        user.createdAt = Objects.requireNonNull(now, "now");
        user.updatedAt = now;
        return user;
    }

    /**
     * A staff member (EMPLOYEE or ADMIN) created by an admin, or the first admin seeded at startup
     * (DESIGN §7, §17). The password is temporary: {@code must_change_password = true}, so their
     * first token only works for change-password (§6.1).
     *
     * <p>No phone, national ID or date of birth: those are for customers' identity checks.
     */
    public static User newStaff(
            String firstName,
            String lastName,
            String email,
            String temporaryPasswordHash,
            Role role,
            Language language,
            Instant now) {
        if (role == Role.CUSTOMER) {
            throw new IllegalArgumentException("A staff member is an EMPLOYEE or an ADMIN");
        }
        User user = new User();
        user.firstName = Objects.requireNonNull(firstName, "firstName");
        user.lastName = Objects.requireNonNull(lastName, "lastName");
        user.email = Objects.requireNonNull(email, "email");
        user.passwordHash = Objects.requireNonNull(temporaryPasswordHash, "temporaryPasswordHash");
        user.language = Objects.requireNonNull(language, "language");
        user.role = role;
        user.status = UserStatus.ACTIVE;
        user.kycStatus = KycStatus.PENDING;
        user.failedLoginAttempts = 0;
        user.mustChangePassword = true;
        user.createdAt = Objects.requireNonNull(now, "now");
        user.updatedAt = now;
        return user;
    }

    /**
     * A KYC decision by staff (DESIGN §7). Only customers go through KYC. A VERIFIED customer is
     * final: their name and birth date are now frozen on that basis, so "un-verifying" would need
     * its own process. PENDING and REJECTED customers can be decided (a rejected customer may
     * have sent better documents).
     */
    public void decideKyc(KycStatus decision, String note, long reviewerId, Instant now) {
        if (decision == KycStatus.PENDING) {
            throw new IllegalArgumentException("A KYC decision is VERIFIED or REJECTED");
        }
        if (role != Role.CUSTOMER) {
            throw new BusinessException(ErrorCode.INVALID_STATE, "Only customers have a KYC review");
        }
        if (kycStatus == KycStatus.VERIFIED) {
            throw new BusinessException(ErrorCode.INVALID_STATE, "This customer is already verified");
        }
        kycStatus = decision;
        kycNote = note;
        kycReviewedBy = reviewerId;
        kycReviewedAt = now;
        updatedAt = now;
    }

    /** @return the old role (for the audit log) */
    public Role changeRole(Role newRole, Instant now) {
        Role old = role;
        if (old == newRole) {
            throw new BusinessException(ErrorCode.INVALID_STATE, "The user already has this role");
        }
        role = Objects.requireNonNull(newRole, "newRole");
        updatedAt = now;
        return old;
    }

    /** Locked by an admin: no login, no refresh, until unlocked. */
    public void lock(Instant now) {
        if (status != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.INVALID_STATE, "Only an active user can be locked");
        }
        status = UserStatus.LOCKED;
        updatedAt = now;
    }

    /**
     * Ends an admin lock, and also a lockout from wrong passwords (support's "unlock my account").
     * Refused when there is nothing to unlock.
     *
     * @return the old status (for the event; equal to the new one when only a lockout ended)
     */
    public UserStatus unlock(Instant now) {
        UserStatus old = status;
        boolean adminLocked = status == UserStatus.LOCKED;
        if (!adminLocked && !isTemporarilyLocked(now)) {
            throw new BusinessException(ErrorCode.INVALID_STATE, "This user is not locked");
        }
        if (adminLocked) {
            status = UserStatus.ACTIVE;
        }
        failedLoginAttempts = 0;
        lockedUntil = null;
        updatedAt = now;
        return old;
    }

    /**
     * The user edits their own profile (DESIGN §7, {@code PUT /api/users/me}).
     *
     * <p>Once KYC is VERIFIED, name and date of birth are what the bank checked against the
     * customer's ID document. Changing them afterwards would make the verification meaningless, so
     * they're frozen: sending the same values is fine (a client can PUT the whole form), a
     * different value is refused. Phone and language can always change.
     *
     * @return true if anything changed (the caller only publishes {@code user.updated} then)
     */
    public boolean updateProfile(
            String newFirstName,
            String newLastName,
            LocalDate newDateOfBirth,
            String newPhone,
            Language newLanguage,
            Instant now) {
        boolean identityChanges = !firstName.equals(newFirstName)
                || !lastName.equals(newLastName)
                || !Objects.equals(dateOfBirth, newDateOfBirth);
        if (identityChanges && kycStatus == KycStatus.VERIFIED) {
            throw new BusinessException(ErrorCode.INVALID_STATE,
                    "Name and date of birth can't be changed after identity verification");
        }
        boolean changed = identityChanges
                || !Objects.equals(phone, newPhone)
                || language != newLanguage;
        if (changed) {
            firstName = newFirstName;
            lastName = newLastName;
            dateOfBirth = newDateOfBirth;
            phone = newPhone;
            language = newLanguage;
            updatedAt = now;
        }
        return changed;
    }

    /**
     * A new password, chosen by the user (change-password or reset-password). It's theirs now, so
     * {@code must_change_password} goes back to false: a staff member's temporary password is
     * replaced, and their next token has roles again. A running wrong-password lockout ends too:
     * whoever sets a new password proved they own the account.
     */
    public void setNewPassword(String newPasswordHash, Instant now) {
        passwordHash = Objects.requireNonNull(newPasswordHash, "newPasswordHash");
        mustChangePassword = false;
        failedLoginAttempts = 0;
        lockedUntil = null;
        updatedAt = now;
    }

    /** True while a lockout from too many wrong passwords is running (DESIGN §6.4). */
    public boolean isTemporarilyLocked(Instant now) {
        return lockedUntil != null && now.isBefore(lockedUntil);
    }

    /**
     * One more wrong password. On the {@code maxAttempts}-th in a row the account is locked until
     * {@code now + lockout}, and the counter starts again from zero, so after the lockout the user
     * gets a fresh set of tries. Returns true when this failure caused the lock.
     */
    public boolean recordFailedLogin(Instant now, int maxAttempts, Duration lockout) {
        failedLoginAttempts++;
        updatedAt = now;
        if (failedLoginAttempts >= maxAttempts) {
            failedLoginAttempts = 0;
            lockedUntil = now.plus(lockout);
            return true;
        }
        return false;
    }

    /** A correct password: the "in a row" count starts again, and the login time is kept. */
    public void recordSuccessfulLogin(Instant now) {
        failedLoginAttempts = 0;
        lockedUntil = null;
        lastLoginAt = now;
        updatedAt = now;
    }

    public int getFailedLoginAttempts() {
        return failedLoginAttempts;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public Long getId() {
        return id;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getPhone() {
        return phone;
    }

    public byte[] getNationalIdEnc() {
        return nationalIdEnc == null ? null : nationalIdEnc.clone();
    }

    public LocalDate getDateOfBirth() {
        return dateOfBirth;
    }

    public Language getLanguage() {
        return language;
    }

    public Role getRole() {
        return role;
    }

    public UserStatus getStatus() {
        return status;
    }

    public KycStatus getKycStatus() {
        return kycStatus;
    }

    public Long getKycReviewedBy() {
        return kycReviewedBy;
    }

    public Instant getKycReviewedAt() {
        return kycReviewedAt;
    }

    public String getKycNote() {
        return kycNote;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public boolean isMustChangePassword() {
        return mustChangePassword;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
