package com.bank.management.notification.inbox;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Every inbox query filters on {@code userId} <b>and</b> {@code inApp}: the user id comes from the
 * token, so one user can never reach another's rows, and email-only notifications (DESIGN §10)
 * never show up.
 */
public interface NotificationRepository extends JpaRepository<Notification, Long> {
    List<Notification> findByUserIdOrderByIdAsc(long userId);

    /** {@code null} type = every type. The index {@code (user_id, created_at, id)} serves the order. */
    @Query("""
            SELECT n FROM Notification n
            WHERE n.userId = :userId AND n.inApp = true
              AND (:type IS NULL OR n.type = :type)
              AND (:unreadOnly = false OR n.readAt IS NULL)
            """)
    Page<Notification> findInbox(
            @Param("userId") long userId,
            @Param("type") NotificationType type,
            @Param("unreadOnly") boolean unreadOnly,
            Pageable pageable);

    long countByUserIdAndInAppTrueAndReadAtIsNull(long userId);

    Optional<Notification> findByIdAndUserIdAndInAppTrue(long id, long userId);

    /** One UPDATE for all of them, instead of loading each row. */
    @Modifying
    @Query("""
            UPDATE Notification n SET n.readAt = :now
            WHERE n.userId = :userId AND n.inApp = true AND n.readAt IS NULL
            """)
    int markAllRead(@Param("userId") long userId, @Param("now") Instant now);
}
