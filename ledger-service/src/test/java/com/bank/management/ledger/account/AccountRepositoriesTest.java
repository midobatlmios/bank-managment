package com.bank.management.ledger.account;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AccountRepositoriesTest {
    @Autowired
    private AccountProductRepository accountProductRepository;

    @Autowired
    private LedgerAccountRepository ledgerAccountRepository;

    @Test
    void loadsSeededProductsAndSystemAccounts() {
        Set<String> seededSystemCodes = Set.of(
                "OWNER_EQUITY_MAD",
                "CASH_VAULT_MAD",
                "FEE_INCOME_MAD",
                "INTEREST_EXPENSE_MAD");

        Set<String> productCodes = accountProductRepository.findAll().stream()
                .map(AccountProduct::getCode)
                .collect(Collectors.toSet());

        assertEquals(Set.of("CURRENT", "SAVINGS"), productCodes);

        List<LedgerAccount> systemAccounts = ledgerAccountRepository.findAll().stream()
                .filter(account -> account.getKind() == AccountKind.SYSTEM)
                .filter(account -> seededSystemCodes.contains(account.getSystemCode()))
                .toList();

        Set<String> systemCodes = systemAccounts.stream()
                .map(LedgerAccount::getSystemCode)
                .collect(Collectors.toSet());

        assertEquals(seededSystemCodes, systemCodes);

        List<Long> ids = systemAccounts.stream()
                .map(LedgerAccount::getId)
                .sorted()
                .toList();

        List<LedgerAccount> lockedAccounts = ledgerAccountRepository.findAllByIdInForUpdate(ids);

        assertEquals(ids, lockedAccounts.stream()
                .map(LedgerAccount::getId)
                .toList());
        assertTrue(lockedAccounts.stream()
                .allMatch(account -> account.getKind() == AccountKind.SYSTEM));
    }
}
