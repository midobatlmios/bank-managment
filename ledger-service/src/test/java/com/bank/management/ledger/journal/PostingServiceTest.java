package com.bank.management.ledger.journal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.ledger.account.AccountProduct;
import com.bank.management.ledger.account.AccountProductRepository;
import com.bank.management.ledger.account.AccountKind;
import com.bank.management.ledger.account.AccountNumberGenerator;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional(isolation = Isolation.READ_COMMITTED)
class PostingServiceTest {
    @Autowired
    private PostingService postingService;

    @Autowired
    private AccountProductRepository productRepository;

    @Autowired
    private LedgerAccountRepository accountRepository;

    @Autowired
    private AccountNumberGenerator accountNumberGenerator;

    @Autowired
    private JournalEntryRepository journalEntryRepository;

    @Autowired
    private PostingRepository postingRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void balancedDraftUpdatesCustomerBalanceButNotSystemAccountRow() {
        LedgerAccount customer = createCustomerAccount("SAVINGS", 15);
        LedgerAccount cashVault = systemAccount("CASH_VAULT_MAD");

        JournalEntry entry = postingService.post(draft(
                "DEPOSIT",
                "CASH_DESK",
                "deposit-" + UUID.randomUUID(),
                List.of(
                        line(cashVault, PostingDirection.DEBIT, "125.50"),
                        line(customer, PostingDirection.CREDIT, "125.50"))));

        LedgerAccount updatedCustomer = accountRepository.findById(customer.getId()).orElseThrow();
        LedgerAccount unchangedCashVault = accountRepository.findById(cashVault.getId()).orElseThrow();
        List<Posting> postings = postingRepository.findAllByEntry_Id(entry.getId());

        assertEquals(0, new BigDecimal("125.50").compareTo(updatedCustomer.getBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(unchangedCashVault.getBalance()));
        assertEquals(2, postings.size());
        assertEquals(
                0,
                new BigDecimal("125.50").compareTo(
                        postings.stream()
                                .filter(posting -> posting.getAccount().getId().equals(customer.getId()))
                                .findFirst()
                                .orElseThrow()
                                .getBalanceAfter()));
        assertNull(postings.stream()
                .filter(posting -> posting.getAccount().getId().equals(cashVault.getId()))
                .findFirst()
                .orElseThrow()
                .getBalanceAfter());
    }

    @Test
    void unbalancedDraftIsRejectedBeforeAnyJournalRowsAreCreated() {
        long journalEntriesBefore = journalEntryRepository.count();
        long postingsBefore = postingRepository.count();

        assertThrows(
                IllegalArgumentException.class,
                () -> draft(
                        "TRANSFER",
                        "TRANSFER",
                        "unbalanced-" + UUID.randomUUID(),
                        List.of(
                                new PostingLine(
                                        1,
                                        PostingDirection.DEBIT,
                                        new BigDecimal("10.00")),
                                new PostingLine(
                                        2,
                                        PostingDirection.CREDIT,
                                        new BigDecimal("9.00")))));

        assertEquals(journalEntriesBefore, journalEntryRepository.count());
        assertEquals(postingsBefore, postingRepository.count());
    }

    @Test
    void debitCannotExceedOverdraftLimit() {
        LedgerAccount customer = createCustomerAccount("CURRENT", 15);
        LedgerAccount cashVault = systemAccount("CASH_VAULT_MAD");
        long journalEntriesBefore = journalEntryRepository.count();

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> postingService.post(draft(
                        "WITHDRAWAL",
                        "CASH_DESK",
                        "withdrawal-" + UUID.randomUUID(),
                        List.of(
                                line(customer, PostingDirection.DEBIT, "1000.01"),
                                line(cashVault, PostingDirection.CREDIT, "1000.01")))));

        assertEquals(ErrorCode.INSUFFICIENT_FUNDS, exception.getErrorCode());
        assertEquals(0, BigDecimal.ZERO.compareTo(customer.getBalance()));
        assertEquals(journalEntriesBefore, journalEntryRepository.count());
    }

    @Test
    void creditToClosedCustomerAccountIsRejected() {
        LedgerAccount customer = createCustomerAccount("SAVINGS", 15);
        LedgerAccount cashVault = systemAccount("CASH_VAULT_MAD");
        jdbcTemplate.update(
                "UPDATE ledger_accounts SET status = 'CLOSED' WHERE id = ?",
                customer.getId());

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> postingService.post(draft(
                        "DEPOSIT",
                        "CASH_DESK",
                        "closed-credit-" + UUID.randomUUID(),
                        List.of(
                                line(cashVault, PostingDirection.DEBIT, "10.00"),
                                line(customer, PostingDirection.CREDIT, "10.00")))));

        assertEquals(ErrorCode.ACCOUNT_CLOSED, exception.getErrorCode());
        assertEquals(0, BigDecimal.ZERO.compareTo(customer.getBalance()));
    }

    @Test
    void duplicateSourceReferenceReturnsDuplicateError() {
        LedgerAccount customer = createCustomerAccount("SAVINGS", 15);
        LedgerAccount cashVault = systemAccount("CASH_VAULT_MAD");
        String sourceRef = "duplicate-" + UUID.randomUUID();
        JournalEntryDraft entryDraft = draft(
                "DEPOSIT",
                "CASH_DESK",
                sourceRef,
                List.of(
                        line(cashVault, PostingDirection.DEBIT, "10.00"),
                        line(customer, PostingDirection.CREDIT, "10.00")));

        postingService.post(entryDraft);
        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> postingService.post(entryDraft));

        assertEquals(ErrorCode.DUPLICATE, exception.getErrorCode());
    }

    private LedgerAccount createCustomerAccount(String productCode, long ownerUserId) {
        AccountProduct product = productRepository.findByCode(productCode).orElseThrow();
        Instant now = Instant.now();
        LedgerAccount account = new LedgerAccount(
                accountNumberGenerator.generateNext(),
                product,
                ownerUserId,
                "Test User.",
                now);
        return accountRepository.saveAndFlush(account);
    }

    private LedgerAccount systemAccount(String systemCode) {
        return accountRepository.findAll().stream()
                .filter(account -> account.getKind() == AccountKind.SYSTEM)
                .filter(account -> systemCode.equals(account.getSystemCode()))
                .findFirst()
                .orElseThrow();
    }

    private JournalEntryDraft draft(
            String type,
            String source,
            String sourceRef,
            List<PostingLine> lines) {
        return new JournalEntryDraft(type, source, sourceRef, "MAD", null, lines);
    }

    private PostingLine line(
            LedgerAccount account,
            PostingDirection direction,
            String amount) {
        return new PostingLine(account.getId(), direction, new BigDecimal(amount));
    }
}
