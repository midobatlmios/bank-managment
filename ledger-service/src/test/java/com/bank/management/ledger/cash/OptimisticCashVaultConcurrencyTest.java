package com.bank.management.ledger.cash;

import org.springframework.test.context.TestPropertySource;

/**
 * Task 6.7.4: concurrency test 5 (inherited, see {@link CashVaultConcurrencyTest}) with
 * {@code banking.transfer.locking=optimistic}. Cash operations always lock, whatever the setting
 * (DESIGN §8.5 "Optimistic mode"); this proves the setting doesn't change that, and that the vault
 * still never becomes a queue.
 */
@TestPropertySource(properties = "banking.transfer.locking=optimistic")
class OptimisticCashVaultConcurrencyTest extends CashVaultConcurrencyTest {
}
