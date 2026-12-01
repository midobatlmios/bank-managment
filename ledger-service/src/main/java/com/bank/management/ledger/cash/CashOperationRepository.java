package com.bank.management.ledger.cash;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CashOperationRepository extends JpaRepository<CashOperation, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select operation from CashOperation operation where operation.id = :id")
    Optional<CashOperation> findByIdForUpdate(@Param("id") long id);

    List<CashOperation> findAllByStatusOrderByCreatedAtAscIdAsc(CashOperationStatus status);

    /** Cash approval expiry job: pending operations created before the cutoff, oldest first. */
    @Query("""
            select operation.id
            from CashOperation operation
            where operation.status = com.bank.management.ledger.cash.CashOperationStatus.PENDING_APPROVAL
              and operation.createdAt <= :createdBefore
            order by operation.createdAt, operation.id
            """)
    List<Long> findPendingApprovalIdsCreatedBefore(
            @Param("createdBefore") java.time.Instant createdBefore,
            org.springframework.data.domain.Pageable page);

    /** Closing (§8.4): a cash operation waiting for its second approver blocks a close. */
    boolean existsByAccountIdAndStatus(long accountId, CashOperationStatus status);
}
