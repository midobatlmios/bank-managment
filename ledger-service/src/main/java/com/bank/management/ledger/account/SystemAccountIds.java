package com.bank.management.ledger.account;

import java.util.Set;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The ids of the system accounts (CASH_VAULT_MAD, OWNER_EQUITY_MAD, ...), kept in memory.
 *
 * <p><b>Why.</b> PostingService must leave system accounts out of its {@code FOR UPDATE} query
 * (DESIGN §4): InnoDB locks every row the query reads, even one a {@code kind = 'CUSTOMER'}
 * filter then drops, so the vault's id in that list made every deposit wait for the previous
 * one. To leave them out, PostingService has to know which ids are system accounts
 * <i>before</i> it locks anything, without an extra query in the posting transaction.
 *
 * <p>System accounts are seeded by Flyway and never change, so their ids are read once when
 * the application is ready (and, as a fallback, on first use). If this list were ever wrong,
 * PostingService's guard refuses to post to a customer account it didn't lock.
 */
@Component
public class SystemAccountIds {
    private final JdbcTemplate jdbcTemplate;
    private volatile Set<Long> ids;

    public SystemAccountIds(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void load() {
        ids = Set.copyOf(jdbcTemplate.queryForList(
                "SELECT id FROM ledger_accounts WHERE kind = 'SYSTEM'", Long.class));
    }

    public boolean isSystemAccount(long accountId) {
        Set<Long> current = ids;
        if (current == null) {
            load();
            current = ids;
        }
        return current.contains(accountId);
    }
}
