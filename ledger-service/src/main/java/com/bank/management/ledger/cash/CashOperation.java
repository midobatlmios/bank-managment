package com.bank.management.ledger.cash;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

@Entity
@Table(name = "cash_operations")
public class CashOperation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 36)
    private String reference;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private CashOperationType type;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CashOperationStatus status;

    @Column(name = "requested_by", nullable = false)
    private long requestedBy;

    @Column(name = "approved_by")
    private Long approvedBy;

    @Column(name = "failure_code", length = 40)
    private String failureCode;

    @Column(name = "journal_entry_id")
    private Long journalEntryId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CashOperation() {
    }

    public CashOperation(
            String reference,
            CashOperationType type,
            long accountId,
            BigDecimal amount,
            String currency,
            CashOperationStatus status,
            long requestedBy,
            String failureCode,
            Long journalEntryId,
            Instant createdAt) {
        this.reference = reference;
        this.type = type;
        this.accountId = accountId;
        this.amount = amount;
        this.currency = currency;
        this.status = status;
        this.requestedBy = requestedBy;
        this.failureCode = failureCode;
        this.journalEntryId = journalEntryId;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getReference() {
        return reference;
    }

    public CashOperationType getType() {
        return type;
    }

    public long getAccountId() {
        return accountId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public CashOperationStatus getStatus() {
        return status;
    }

    public long getRequestedBy() {
        return requestedBy;
    }

    public Long getApprovedBy() {
        return approvedBy;
    }

    public String getFailureCode() {
        return failureCode;
    }

    public Long getJournalEntryId() {
        return journalEntryId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** Four-eyes rule (DESIGN §8.3): a pending operation can be approved or rejected for 24 h. */
    public static final Duration APPROVAL_WINDOW = Duration.ofHours(24);

    /** True once 24 h have passed since the operation was created, whatever its status. */
    public boolean approvalWindowClosed(Instant now) {
        return !now.isBefore(createdAt.plus(APPROVAL_WINDOW));
    }

    /** The cash approval expiry job: PENDING_APPROVAL → EXPIRED, after the 24 h window. */
    public void expire(Instant updatedAt) {
        requirePendingApproval();
        if (!approvalWindowClosed(updatedAt)) {
            throw new IllegalStateException("A cash operation can only expire after " + APPROVAL_WINDOW);
        }
        this.status = CashOperationStatus.EXPIRED;
        this.updatedAt = updatedAt;
    }

    public void complete(long approverId, long journalEntryId, Instant updatedAt) {
        requirePendingApproval();
        this.status = CashOperationStatus.COMPLETED;
        this.approvedBy = approverId;
        this.journalEntryId = journalEntryId;
        this.updatedAt = updatedAt;
    }

    public void reject(Instant updatedAt) {
        requirePendingApproval();
        this.status = CashOperationStatus.REJECTED;
        this.updatedAt = updatedAt;
    }

    public void fail(String failureCode, Instant updatedAt) {
        requirePendingApproval();
        this.status = CashOperationStatus.FAILED;
        this.failureCode = failureCode;
        this.updatedAt = updatedAt;
    }

    private void requirePendingApproval() {
        if (status != CashOperationStatus.PENDING_APPROVAL) {
            throw new IllegalStateException("Only pending cash operations can be approved or rejected");
        }
    }
}
