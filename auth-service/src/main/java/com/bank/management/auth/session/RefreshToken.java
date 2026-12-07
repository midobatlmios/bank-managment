package com.bank.management.auth.session;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One refresh token (DESIGN §6.1, table {@code refresh_tokens}). Only the SHA-256 hash of the
 * token is stored: someone who reads this table still can't use any token.
 *
 * <p>{@code familyId} groups the chain of tokens that come from one login. Rotation and reuse
 * detection (task 3.5) work on the family.
 */
@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Column(name = "family_id", nullable = false, length = 36)
    private String familyId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "token_hash", nullable = false, length = 32)
    private byte[] tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "replaced_by_id")
    private Long replacedById;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected RefreshToken() {
        // for JPA
    }

    public RefreshToken(long userId, String familyId, byte[] tokenHash, Instant expiresAt, Instant createdAt) {
        this.userId = userId;
        this.familyId = Objects.requireNonNull(familyId, "familyId");
        this.tokenHash = Objects.requireNonNull(tokenHash, "tokenHash").clone();
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    public boolean isRevoked() {
        return revokedAt != null;
    }

    /** Valid until {@code expiresAt}, not including it. */
    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt);
    }

    /** Rotation: this token is used up, and {@code replacedById} is the one that took its place. */
    public void replaceWith(long replacedById, Instant now) {
        this.revokedAt = Objects.requireNonNull(now, "now");
        this.replacedById = replacedById;
    }

    public Long getReplacedById() {
        return replacedById;
    }

    public Long getId() {
        return id;
    }

    public long getUserId() {
        return userId;
    }

    public String getFamilyId() {
        return familyId;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }
}
