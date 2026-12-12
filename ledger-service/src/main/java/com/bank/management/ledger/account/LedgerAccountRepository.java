package com.bank.management.ledger.account;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;

public interface LedgerAccountRepository extends JpaRepository<LedgerAccount, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select account
            from LedgerAccount account
            where account.id in :ids
              and account.kind = com.bank.management.ledger.account.AccountKind.CUSTOMER
            order by account.id asc
            """)
    List<LedgerAccount> findCustomerAccountsByIdInForUpdate(@Param("ids") Collection<Long> ids);

    /**
     * {@code SELECT ... FOR SHARE}, ascending id. For transactions that insert rows pointing at
     * these accounts without moving money (DESIGN §5.2 "Foreign keys lock too"): taking the
     * shared locks here, in id order, stops the foreign-key checks from taking them later in
     * column order, which could deadlock with a money transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            select account
            from LedgerAccount account
            where account.id in :ids
              and account.kind = com.bank.management.ledger.account.AccountKind.CUSTOMER
            order by account.id asc
            """)
    List<LedgerAccount> findCustomerAccountsByIdInForShare(@Param("ids") Collection<Long> ids);

    /**
     * The same accounts as {@link #findCustomerAccountsByIdInForUpdate}, read <b>without</b> a lock:
     * an optimistic transfer (DESIGN §8.5, task 6.7). Their {@code @Version} is checked when they are
     * updated.
     */
    @Query("""
            select account
            from LedgerAccount account
            where account.id in :ids
              and account.kind = com.bank.management.ledger.account.AccountKind.CUSTOMER
            order by account.id asc
            """)
    List<LedgerAccount> findCustomerAccountsByIdIn(@Param("ids") Collection<Long> ids);

    @Query("""
            select count(account)
            from LedgerAccount account
            where account.ownerUserId = :ownerUserId
              and account.product.id = :productId
              and account.kind = com.bank.management.ledger.account.AccountKind.CUSTOMER
            """)
    long countCustomerAccountsForOwnerAndProduct(
            @Param("ownerUserId") long ownerUserId,
            @Param("productId") long productId);

    @EntityGraph(attributePaths = "product")
    List<LedgerAccount> findAllByOwnerUserIdAndKindOrderByIdAsc(
            long ownerUserId,
            AccountKind kind);

    java.util.Optional<LedgerAccount> findBySystemCode(String systemCode);

    @Query("""
            select account
            from LedgerAccount account
            where account.accountNumber = :accountNumber
              and account.kind = com.bank.management.ledger.account.AccountKind.CUSTOMER
            """)
    java.util.Optional<LedgerAccount> findCustomerAccountByAccountNumber(
            @Param("accountNumber") String accountNumber);

    @EntityGraph(attributePaths = "product")
    @Query("""
            select account
            from LedgerAccount account
            where account.id = :id
              and account.kind = com.bank.management.ledger.account.AccountKind.CUSTOMER
            """)
    java.util.Optional<LedgerAccount> findCustomerAccountById(@Param("id") long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select account
            from LedgerAccount account
            where account.id in :ids
            order by account.id asc
            """)
    List<LedgerAccount> findAllByIdInForUpdate(@Param("ids") Collection<Long> ids);
}
