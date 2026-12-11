package com.bank.management.ledger.transfer;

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
import java.math.BigDecimal;
import java.time.Instant;

/**
 * One row of {@code transfers} (DESIGN §8.1).
 *
 * <p>One factory per way a transfer can start: {@link #completed}, {@link #failed},
 * {@link #onHold}, {@link #rejected}. Later changes (cancel; release and expiry in Phase 4)
 * go through methods, so @Version goes up and events can carry the new version.
 */
@Entity
@Table(name = "transfers")
public class Transfer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 36)
    private String reference;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Column(name = "from_account_id", nullable = false)
    private long fromAccountId;

    @Column(name = "to_account_id", nullable = false)
    private long toAccountId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(length = 140)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private TransferStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "hold_reason", length = 20)
    private HoldReason holdReason;

    @Column(name = "hold_expires_at")
    private Instant holdExpiresAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "fraud_decision", length = 10)
    private TransferFraudDecision fraudDecision;

    @Column(name = "fraud_score")
    private Integer fraudScore;

    @Column(name = "failure_code", length = 40)
    private String failureCode;

    @Column(name = "journal_entry_id")
    private Long journalEntryId;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Transfer() {
    }

    private Transfer(
            String reference,
            CheckedTransfer checked,
            TransferStatus status,
            FraudOutcome fraud,
            Instant now) {
        this.reference = reference;
        this.userId = checked.userId();
        this.fromAccountId = checked.sourceAccountId();
        this.toAccountId = checked.destinationAccountId();
        this.amount = checked.amount();
        this.currency = checked.currency();
        this.description = checked.description();
        this.status = status;
        this.fraudDecision = fraud.decision();
        this.fraudScore = fraud.score();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static Transfer completed(
            String reference,
            CheckedTransfer checked,
            FraudOutcome fraud,
            long journalEntryId,
            Instant now) {
        Transfer transfer = new Transfer(reference, checked, TransferStatus.COMPLETED, fraud, now);
        transfer.journalEntryId = journalEntryId;
        transfer.completedAt = now;
        return transfer;
    }

    public static Transfer failed(
            String reference,
            CheckedTransfer checked,
            FraudOutcome fraud,
            String failureCode,
            Instant now) {
        Transfer transfer = new Transfer(reference, checked, TransferStatus.FAILED, fraud, now);
        transfer.failureCode = failureCode;
        return transfer;
    }

    public static Transfer onHold(
            String reference,
            CheckedTransfer checked,
            FraudOutcome fraud,
            HoldReason holdReason,
            Instant holdExpiresAt,
            Instant now) {
        Transfer transfer = new Transfer(reference, checked, TransferStatus.ON_HOLD, fraud, now);
        transfer.holdReason = holdReason;
        transfer.holdExpiresAt = holdExpiresAt;
        return transfer;
    }

    public static Transfer rejected(
            String reference,
            CheckedTransfer checked,
            FraudOutcome fraud,
            Instant now) {
        Transfer transfer = new Transfer(reference, checked, TransferStatus.REJECTED, fraud, now);
        transfer.failureCode = "TRANSFER_REJECTED";
        return transfer;
    }

    /** Only an ON_HOLD transfer can be cancelled (DESIGN §8.3); the caller checks the owner. */
    public void cancel(Instant now) {
        if (status != TransferStatus.ON_HOLD) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE,
                    "Only a transfer that is on hold can be cancelled");
        }
        this.status = TransferStatus.CANCELLED;
        this.failureCode = "CANCELLED";
        this.updatedAt = now;
    }

    /** True when this is still a hold and its 48 h are over (DESIGN §8.5 "Held transfers"). */
    public boolean holdHasExpired(Instant now) {
        return status == TransferStatus.ON_HOLD && holdExpiresAt != null && !now.isBefore(holdExpiresAt);
    }

    /** The hold-expiry job: ON_HOLD → EXPIRED. Published as transfer.failed with code EXPIRED (§8.8). */
    public void expire(Instant now) {
        if (!holdHasExpired(now)) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE,
                    "Only a transfer whose hold has run out can expire");
        }
        this.status = TransferStatus.EXPIRED;
        this.failureCode = "EXPIRED";
        this.updatedAt = now;
    }

    /**
     * Fraud said FALSE_POSITIVE and the money moved now (DESIGN §8.5 "Held transfers", task 5.8).
     * {@code holdReason} stays: the history shows the transfer was held, and why.
     */
    public void completeHold(long journalEntryId, Instant now) {
        requireOnHold();
        this.status = TransferStatus.COMPLETED;
        this.journalEntryId = journalEntryId;
        this.completedAt = now;
        this.updatedAt = now;
    }

    /** FALSE_POSITIVE, but the money couldn't move (insufficient funds, frozen, limit). */
    public void failHold(String failureCode, Instant now) {
        requireOnHold();
        this.status = TransferStatus.FAILED;
        this.failureCode = failureCode;
        this.updatedAt = now;
    }

    /**
     * Task 5.9: fraud-service answered the recheck. Its real decision replaces UNCHECKED, so the
     * history (and {@code transfer.completed}) shows what it said.
     */
    public void recordFraudRecheck(FraudOutcome fraud, Instant now) {
        requireOnHold();
        this.fraudDecision = fraud.decision();
        this.fraudScore = fraud.score();
        this.updatedAt = now;
    }

    /** Task 5.9: REVIEW at the recheck. Still held, now for staff; the 48 h still count from the start. */
    public void reviewHold(FraudOutcome fraud, Instant now) {
        recordFraudRecheck(fraud, now);
        this.holdReason = HoldReason.FRAUD_REVIEW;
    }

    /** Fraud confirmed: the held transfer never runs. */
    public void rejectHold(Instant now) {
        requireOnHold();
        this.status = TransferStatus.REJECTED;
        this.failureCode = "TRANSFER_REJECTED";
        this.updatedAt = now;
    }

    private void requireOnHold() {
        if (status != TransferStatus.ON_HOLD) {
            throw new IllegalStateException("Transfer " + reference + " is " + status + ", not ON_HOLD");
        }
    }

    public Long getId() {
        return id;
    }

    public String getReference() {
        return reference;
    }

    public long getUserId() {
        return userId;
    }

    public long getFromAccountId() {
        return fromAccountId;
    }

    public long getToAccountId() {
        return toAccountId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public String getDescription() {
        return description;
    }

    public TransferStatus getStatus() {
        return status;
    }

    public TransferFraudDecision getFraudDecision() {
        return fraudDecision;
    }

    public Integer getFraudScore() {
        return fraudScore;
    }

    public HoldReason getHoldReason() {
        return holdReason;
    }

    public Instant getHoldExpiresAt() {
        return holdExpiresAt;
    }

    public String getFailureCode() {
        return failureCode;
    }

    public Long getJournalEntryId() {
        return journalEntryId;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
