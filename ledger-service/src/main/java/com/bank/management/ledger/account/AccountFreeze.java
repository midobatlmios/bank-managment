package com.bank.management.ledger.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "account_freezes")
public class AccountFreeze {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 20)
    private FreezeType type;

    @Column(nullable = false, length = 500)
    private String reason;

    @Column(name = "external_ref", length = 64)
    private String externalRef;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "released_at")
    private Instant releasedAt;

    @Column(name = "released_by")
    private Long releasedBy;

    @Column(name = "release_note", length = 500)
    private String releaseNote;

    protected AccountFreeze() {
    }

    public AccountFreeze(
            long accountId,
            FreezeType type,
            String reason,
            String externalRef,
            Long createdBy,
            Instant createdAt) {
        this.accountId = accountId;
        this.type = type;
        this.reason = reason;
        this.externalRef = externalRef;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    public void release(Long releasedBy, String releaseNote, Instant releasedAt) {
        this.releasedBy = releasedBy;
        this.releaseNote = releaseNote;
        this.releasedAt = releasedAt;
    }

    public Long getId() {
        return id;
    }

    public Long getAccountId() {
        return accountId;
    }

    public FreezeType getType() {
        return type;
    }

    public String getReason() {
        return reason;
    }

    public String getExternalRef() {
        return externalRef;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getReleasedAt() {
        return releasedAt;
    }

    public Long getReleasedBy() {
        return releasedBy;
    }

    public String getReleaseNote() {
        return releaseNote;
    }
}
