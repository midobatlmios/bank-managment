package com.bank.management.notification.email;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailDeliveryRepository extends JpaRepository<EmailDelivery, Long> {
    /** Oldest first. The index {@code (status, next_attempt_at, id)} serves this query. */
    @Query("""
            SELECT d.id FROM EmailDelivery d
            WHERE d.status = com.bank.management.notification.email.EmailDeliveryStatus.PENDING
              AND d.nextAttemptAt <= :now
            ORDER BY d.nextAttemptAt, d.id
            """)
    List<Long> findDueIds(@Param("now") Instant now, Pageable pageable);

    Optional<EmailDelivery> findByNotificationId(long notificationId);
}
