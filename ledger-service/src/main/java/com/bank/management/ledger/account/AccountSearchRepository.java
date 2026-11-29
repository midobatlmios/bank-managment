package com.bank.management.ledger.account;

import java.math.BigDecimal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Staff account search: one query per page, whatever the filters.
 *
 * <p>"Frozen?" is answered inside the query with an {@code exists} subquery, for the column
 * and for the filter. Loading each account and then asking about its freezes would be one
 * more query per row (the N+1 problem). Each filter is switched off when its value is null.
 *
 * <p>The pieces are joined with explicit {@code " "}: a Java text block drops the spaces at
 * the end of its lines, so {@code """ ... case when """ + X} would glue "when" to X.
 */
public interface AccountSearchRepository extends Repository<LedgerAccount, Long> {
    String ACTIVE_FREEZE = "exists (select f.id from AccountFreeze f"
            + " where f.accountId = account.id and f.releasedAt is null)";

    String FILTER = " from LedgerAccount account"
            + " join account.product product"
            + " where account.kind = com.bank.management.ledger.account.AccountKind.CUSTOMER"
            + " and (:accountNumber is null or account.accountNumber = :accountNumber)"
            + " and (:ownerUserId is null or account.ownerUserId = :ownerUserId)"
            + " and (:status is null or account.status = :status)"
            + " and (:productCode is null or product.code = :productCode)"
            + " and (:frozen is null"
            + "      or (:frozen = true and " + ACTIVE_FREEZE + ")"
            + "      or (:frozen = false and not " + ACTIVE_FREEZE + "))"
            + " and (:minBalance is null or account.balance >= :minBalance)"
            + " and (:maxBalance is null or account.balance <= :maxBalance)";

    String RESULT = "select new com.bank.management.ledger.account.AccountSearchResult("
            + " account.id, account.accountNumber, account.ownerUserId, account.ownerDisplayName,"
            + " product.code, account.currency, account.balance, account.status,"
            + " case when " + ACTIVE_FREEZE + " then true else false end,"
            + " account.openedAt)";

    @Query(value = RESULT + FILTER, countQuery = "select count(account)" + FILTER)
    Page<AccountSearchResult> search(
            @Param("accountNumber") String accountNumber,
            @Param("ownerUserId") Long ownerUserId,
            @Param("status") AccountStatus status,
            @Param("productCode") String productCode,
            @Param("frozen") Boolean frozen,
            @Param("minBalance") BigDecimal minBalance,
            @Param("maxBalance") BigDecimal maxBalance,
            Pageable pageable);
}
