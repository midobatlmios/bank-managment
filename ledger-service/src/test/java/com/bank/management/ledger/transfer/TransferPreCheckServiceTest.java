package com.bank.management.ledger.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.ledger.account.AccountNumberGenerator;
import com.bank.management.ledger.account.AccountProduct;
import com.bank.management.ledger.account.AccountProductRepository;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs on ledger_test. Each test is rolled back by @Transactional, so nothing is left behind.
 * Seeded CURRENT product: per-transfer limit 2,000.00.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TransferPreCheckServiceTest {
    private static final long ALICE = 15;
    private static final long BOB = 16;

    @Autowired
    private TransferPreCheckService preCheckService;

    @Autowired
    private AccountProductRepository productRepository;

    @Autowired
    private LedgerAccountRepository accountRepository;

    @Autowired
    private AccountNumberGenerator accountNumberGenerator;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    private LedgerAccount aliceAccount;
    private LedgerAccount bobAccount;

    @BeforeEach
    void createAccounts() {
        aliceAccount = createAccount(ALICE);
        bobAccount = createAccount(BOB);
    }

    @Test
    void validTransferPassesAndReturnsWhatTheMoneyTransactionNeeds() {
        CheckedTransfer checked = preCheckService.check(
                ALICE, request(aliceAccount.getId(), bobAccount.getAccountNumber(), "800.00"));

        assertEquals(ALICE, checked.userId());
        assertEquals(aliceAccount.getId(), checked.sourceAccountId());
        assertEquals(bobAccount.getId(), checked.destinationAccountId());
        assertEquals(BOB, checked.destinationOwnerUserId());
        assertEquals("MAD", checked.currency());
        assertEquals(0, new BigDecimal("800.00").compareTo(checked.amount()));
        assertEquals("Rent", checked.description());
    }

    @Test
    void amountExactlyAtThePerTransferLimitIsAllowed() {
        preCheckService.check(ALICE, request(aliceAccount.getId(), bobAccount.getAccountNumber(), "2000.00"));
    }

    @Test
    void amountAboveThePerTransferLimitIsRejected() {
        assertCode(
                ErrorCode.PER_TRANSFER_LIMIT_EXCEEDED,
                request(aliceAccount.getId(), bobAccount.getAccountNumber(), "2000.01"));
    }

    @Test
    void transferToTheSameAccountIsRejected() {
        assertCode(
                ErrorCode.SAME_ACCOUNT,
                request(aliceAccount.getId(), aliceAccount.getAccountNumber(), "10.00"));
    }

    @Test
    void transferBetweenDifferentCurrenciesIsRejected() {
        setColumn(bobAccount, "currency", "EUR");

        assertCode(
                ErrorCode.CURRENCY_MISMATCH,
                request(aliceAccount.getId(), bobAccount.getAccountNumber(), "10.00"));
    }

    @Test
    void unknownDestinationNumberIsNotFound() {
        String validButUnused = accountNumberGenerator.generate(9_999_999_999_999_999L);

        assertNotFound(request(aliceAccount.getId(), validButUnused, "10.00"));
    }

    @Test
    void closedDestinationIsNotFoundSoClosedNumbersCannotBeProbed() {
        setColumn(bobAccount, "status", "CLOSED");

        assertNotFound(request(aliceAccount.getId(), bobAccount.getAccountNumber(), "10.00"));
    }

    @Test
    void someoneElsesSourceAccountIsNotFoundNotForbidden() {
        // Bob tries to send money from Alice's account: same 404 as a missing account (§6.4).
        assertNotFound(BOB, request(aliceAccount.getId(), bobAccount.getAccountNumber(), "10.00"));
    }

    @Test
    void missingSourceAccountIsNotFound() {
        assertNotFound(request(Long.MAX_VALUE, bobAccount.getAccountNumber(), "10.00"));
    }

    @Test
    void closedSourceAccountIsRejected() {
        setColumn(aliceAccount, "status", "CLOSED");

        assertCode(
                ErrorCode.ACCOUNT_CLOSED,
                request(aliceAccount.getId(), bobAccount.getAccountNumber(), "10.00"));
    }

    @Test
    void checksDoNotChangeAnyBalance() {
        preCheckService.check(ALICE, request(aliceAccount.getId(), bobAccount.getAccountNumber(), "800.00"));
        entityManager.clear();

        assertEquals(0, BigDecimal.ZERO.compareTo(
                accountRepository.findById(aliceAccount.getId()).orElseThrow().getBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(
                accountRepository.findById(bobAccount.getId()).orElseThrow().getBalance()));
    }

    private LedgerAccount createAccount(long ownerUserId) {
        AccountProduct product = productRepository.findByCode("CURRENT").orElseThrow();
        return accountRepository.saveAndFlush(new LedgerAccount(
                accountNumberGenerator.generateNext(),
                product,
                ownerUserId,
                "User " + ownerUserId + ".",
                Instant.now()));
    }

    /**
     * Changes a column with plain SQL (there is no "close account" or multi-currency code yet),
     * then clears Hibernate's cache so the service reads the new value, not the old object.
     */
    private void setColumn(LedgerAccount account, String column, String value) {
        jdbcTemplate.update(
                "UPDATE ledger_accounts SET " + column + " = ? WHERE id = ?",
                value,
                account.getId());
        entityManager.clear();
    }

    private static TransferRequest request(long fromAccountId, String toAccountNumber, String amount) {
        return new TransferRequest(fromAccountId, toAccountNumber, new BigDecimal(amount), "Rent");
    }

    private void assertCode(ErrorCode expected, TransferRequest request) {
        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> preCheckService.check(ALICE, request));
        assertEquals(expected, exception.getErrorCode());
    }

    private void assertNotFound(TransferRequest request) {
        assertNotFound(ALICE, request);
    }

    private void assertNotFound(long userId, TransferRequest request) {
        BusinessException exception = assertThrows(
                NotFoundException.class,
                () -> preCheckService.check(userId, request));
        assertEquals(ErrorCode.NOT_FOUND, exception.getErrorCode());
        assertEquals(404, exception.getErrorCode().httpStatus());
    }
}
