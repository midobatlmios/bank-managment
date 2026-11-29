package com.bank.management.ledger.statement;

import com.bank.management.ledger.journal.Posting;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Statement reads. Both queries build {@link StatementLine} directly in the SELECT
 * ({@code select new ...}): one query with a join, instead of loading Posting entities and
 * then lazily loading each one's journal entry (one extra query per line, the "N+1" problem).
 * They filter on {@code (account_id, created_at)}, which the index {@code idx_account_time} covers.
 */
public interface StatementRepository extends Repository<Posting, Long> {
    String LINE = """
            new com.bank.management.ledger.statement.StatementLine(
                posting.id,
                posting.createdAt,
                entry.type,
                posting.direction,
                posting.amount,
                posting.balanceAfter,
                entry.currency,
                entry.description,
                case when entry.source in ('TRANSFER', 'CASH_DESK') then entry.sourceRef
                     else entry.reference end)
            """;

    String FILTER = """
            from Posting posting
            join posting.entry entry
            where posting.account.id = :accountId
              and (:createdFrom is null or posting.createdAt >= :createdFrom)
              and (:createdTo is null or posting.createdAt < :createdTo)
            """;

    /** Newest first; the sort comes from the Pageable. An explicit count query keeps the count simple. */
    @Query(value = "select " + LINE + FILTER, countQuery = "select count(posting) " + FILTER)
    Page<StatementLine> findPage(
            @Param("accountId") long accountId,
            @Param("createdFrom") Instant createdFrom,
            @Param("createdTo") Instant createdTo,
            Pageable pageable);

    /** Oldest first, so balance_after reads top to bottom like a paper statement. */
    @Query("select " + LINE + FILTER + " order by posting.createdAt asc, posting.id asc")
    List<StatementLine> findAllOldestFirst(
            @Param("accountId") long accountId,
            @Param("createdFrom") Instant createdFrom,
            @Param("createdTo") Instant createdTo);
}
