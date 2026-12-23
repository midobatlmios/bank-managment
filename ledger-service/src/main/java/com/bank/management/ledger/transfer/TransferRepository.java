package com.bank.management.ledger.transfer;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransferRepository extends JpaRepository<Transfer, Long> {
    /**
     * Money already "used" today by this account (DESIGN §8.5 step 6.3).
     * ON_HOLD counts too: a held transfer may still complete, so it reserves its share.
     * {@code excludedTransferId} leaves one transfer out: a held transfer being run now (task 5.8)
     * is in this sum itself. {@code null} for a new transfer, which isn't saved yet.
     * Uses the index {@code idx_from_time (from_account_id, created_at)}.
     */
    @Query("""
            select coalesce(sum(transfer.amount), 0)
            from Transfer transfer
            where transfer.fromAccountId = :accountId
              and transfer.status in (
                  com.bank.management.ledger.transfer.TransferStatus.COMPLETED,
                  com.bank.management.ledger.transfer.TransferStatus.ON_HOLD)
              and transfer.createdAt >= :dayStart
              and transfer.createdAt < :dayEnd
              and (:excludedTransferId is null or transfer.id <> :excludedTransferId)
            """)
    BigDecimal sumUsedToday(
            @Param("accountId") long accountId,
            @Param("dayStart") Instant dayStart,
            @Param("dayEnd") Instant dayEnd,
            @Param("excludedTransferId") Long excludedTransferId);

    /** Closing (§8.4): a held transfer in either direction would fail on release, so it blocks a close. */
    @Query("""
            select count(transfer) > 0
            from Transfer transfer
            where transfer.status = com.bank.management.ledger.transfer.TransferStatus.ON_HOLD
              and (transfer.fromAccountId = :accountId or transfer.toAccountId = :accountId)
            """)
    boolean existsOnHoldTouching(@Param("accountId") long accountId);

    /** Hold expiry job: holds whose time is up, oldest first. Uses idx_status_hold. */
    @Query("""
            select transfer.id
            from Transfer transfer
            where transfer.status = com.bank.management.ledger.transfer.TransferStatus.ON_HOLD
              and transfer.holdExpiresAt <= :now
            order by transfer.holdExpiresAt, transfer.id
            """)
    List<Long> findExpiredHoldIds(
            @Param("now") Instant now,
            Pageable page);

    /**
     * Fraud recheck job (task 5.9): holds made while fraud-service was down, still inside their 48 h,
     * oldest first. Uses idx_status_hold. Read without a lock: the job locks each one before changing it.
     */
    @Query("""
            select transfer
            from Transfer transfer
            where transfer.status = com.bank.management.ledger.transfer.TransferStatus.ON_HOLD
              and transfer.holdReason = com.bank.management.ledger.transfer.HoldReason.FRAUD_UNAVAILABLE
              and transfer.holdExpiresAt > :now
            order by transfer.createdAt, transfer.id
            """)
    List<Transfer> findUnavailableHolds(
            @Param("now") Instant now,
            Pageable page);

    /** For reading only (task 7B.12). To change the transfer, use the locking one below. */
    Optional<Transfer> findByReference(String reference);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select transfer from Transfer transfer where transfer.id = :id")
    Optional<Transfer> findByIdForUpdate(@Param("id") long id);

    /**
     * Fraud events name a transfer by its reference (task 5.8). Locked: the customer may cancel it, or
     * the expiry job expire it, at the same moment, and only one of them may change it.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select transfer from Transfer transfer where transfer.reference = :reference")
    Optional<Transfer> findByReferenceForUpdate(@Param("reference") String reference);

    /**
     * One query for both "my transfers" and staff search. Every filter is optional:
     * {@code (:x is null or ...)} turns a filter off when its value is null.
     * {@code accountId} matches either side, so staff see money going in and out.
     */
    @Query("""
            select transfer
            from Transfer transfer
            where (:userId is null or transfer.userId = :userId)
              and (:accountId is null
                   or transfer.fromAccountId = :accountId
                   or transfer.toAccountId = :accountId)
              and (:status is null or transfer.status = :status)
              and (:createdFrom is null or transfer.createdAt >= :createdFrom)
              and (:createdTo is null or transfer.createdAt < :createdTo)
            """)
    Page<Transfer> search(
            @Param("userId") Long userId,
            @Param("accountId") Long accountId,
            @Param("status") TransferStatus status,
            @Param("createdFrom") Instant createdFrom,
            @Param("createdTo") Instant createdTo,
            Pageable pageable);
}
