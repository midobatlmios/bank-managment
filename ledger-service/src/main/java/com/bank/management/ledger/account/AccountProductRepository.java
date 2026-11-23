package com.bank.management.ledger.account;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.repository.query.Param;

public interface AccountProductRepository extends JpaRepository<AccountProduct, Long> {
    Optional<AccountProduct> findByCode(String code);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select product from AccountProduct product where product.code = :code")
    Optional<AccountProduct> findByCodeForUpdate(@Param("code") String code);
}
