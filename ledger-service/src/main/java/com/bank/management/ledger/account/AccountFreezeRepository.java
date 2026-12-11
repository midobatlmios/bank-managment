package com.bank.management.ledger.account;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountFreezeRepository extends JpaRepository<AccountFreeze, Long> {
    boolean existsByAccountIdAndReleasedAtIsNull(long accountId);

    List<AccountFreeze> findAllByAccountIdAndReleasedAtIsNullOrderByIdAsc(long accountId);

    Optional<AccountFreeze> findByIdAndAccountId(long id, long accountId);

    List<AccountFreeze> findAllByAccountIdAndTypeAndReleasedAtIsNull(long accountId, FreezeType type);

    /** A FRAUD freeze by its alert id (task 5.8). {@code uk_freeze_ext (type, external_ref)}: at most one. */
    Optional<AccountFreeze> findByTypeAndExternalRef(FreezeType type, String externalRef);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select freeze from AccountFreeze freeze where freeze.id = :id and freeze.accountId = :accountId")
    Optional<AccountFreeze> findByIdAndAccountIdForUpdate(
            @Param("id") long id,
            @Param("accountId") long accountId);
}
