package com.bank.management.ledger.demo;

import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.account.AccountResponse;
import com.bank.management.ledger.account.AccountService;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.cash.CashOperationRequest;
import com.bank.management.ledger.cash.CashOperationTransactionService;
import com.bank.management.ledger.cash.CashOperationType;
import com.bank.management.ledger.demo.DemoCustomerSource.DemoCustomers;
import com.bank.management.ledger.idempotency.IdempotencyService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Profile {@code demo} (DESIGN §17, task 6.3): every demo customer of auth-service gets a CURRENT account
 * and a starting cash deposit, and the list is written to a CSV for the k6 scripts.
 *
 * <p><b>Through the normal services, not SQL.</b> The account is opened by {@link AccountService} (which
 * asks auth whether the user is VERIFIED), the money comes in as a real cash deposit from the vault, posted
 * by PostingService. So the demo data obeys every rule, and reconciliation stays OK.
 *
 * <p><b>Runs again without harm.</b> A customer with a CURRENT account keeps it; an account with a cash
 * operation gets no second deposit. A crash halfway is finished by the next start.
 *
 * <p>The deposit calls the transaction step of the cash desk directly: the desk itself takes the cashier
 * from the logged-in user, and at startup nobody is logged in. The admin (from auth) is recorded instead:
 * as {@code requested_by}, and as the actor of the audit entry (for which the seeder acts as the admin
 * during each deposit, then forgets it).
 */
@Component
@Profile("demo")
public class DemoDataSeeder implements ApplicationRunner {
    private static final Logger LOGGER = LoggerFactory.getLogger(DemoDataSeeder.class);
    private static final String PRODUCT = "CURRENT";
    private static final String CASH_VAULT = "CASH_VAULT_MAD";
    private static final String SCOPE = "demo-seed";

    private final DemoCustomerSource source;
    private final AccountService accountService;
    private final LedgerAccountRepository accountRepository;
    private final CashOperationTransactionService cashTransactions;
    private final IdempotencyService idempotencyService;
    private final JdbcTemplate jdbcTemplate;
    private final BigDecimal startingBalance;
    private final Path exportFile;
    private final boolean seedOnStartup;

    public DemoDataSeeder(
            DemoCustomerSource source,
            AccountService accountService,
            LedgerAccountRepository accountRepository,
            CashOperationTransactionService cashTransactions,
            IdempotencyService idempotencyService,
            JdbcTemplate jdbcTemplate,
            @Value("${banking.demo.starting-balance:10000.00}") BigDecimal startingBalance,
            @Value("${banking.demo.export-file:load-tests/data/demo-customers.csv}") Path exportFile,
            @Value("${banking.demo.seed-on-startup:true}") boolean seedOnStartup) {
        this.source = source;
        this.accountService = accountService;
        this.accountRepository = accountRepository;
        this.cashTransactions = cashTransactions;
        this.idempotencyService = idempotencyService;
        this.jdbcTemplate = jdbcTemplate;
        this.startingBalance = startingBalance;
        this.exportFile = exportFile;
        this.seedOnStartup = seedOnStartup;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (seedOnStartup) {
            seed();
        }
    }

    /** What one run did. */
    public record Result(int customers, int accountsOpened, int depositsMade, Path exportFile) {
    }

    public Result seed() {
        DemoCustomers demo = source.fetch();
        LedgerAccount vault = accountRepository.findBySystemCode(CASH_VAULT)
                .orElseThrow(() -> new IllegalStateException(CASH_VAULT + " system account is missing"));

        int opened = 0;
        int deposited = 0;
        List<String> lines = new ArrayList<>();
        lines.add("email,userId,accountId,accountNumber");
        for (DemoCustomers.Customer customer : demo.customers()) {
            Account account = findCurrentAccount(customer.userId());
            if (account == null) {
                AccountResponse created = accountService.openForUser(PRODUCT, customer.userId());
                account = new Account(created.id(), created.accountNumber(), created.currency());
                opened++;
            }
            if (!hasCashOperation(account.id())) {
                deposit(account, customer.userId(), demo.operatorUserId(), vault.getId());
                deposited++;
            }
            lines.add(customer.email() + "," + customer.userId() + "," + account.id() + "," + account.number());
            if ((opened + deposited) > 0 && (opened + deposited) % 200 == 0) {
                LOGGER.info("Demo data: {} accounts opened, {} deposits so far", opened, deposited);
            }
        }
        writeExport(lines);
        LOGGER.info("Demo data ready: {} customers, {} accounts opened and {} deposits of {} now; list in {}",
                demo.customers().size(), opened, deposited, startingBalance, exportFile.toAbsolutePath());
        return new Result(demo.customers().size(), opened, deposited, exportFile);
    }

    private Account findCurrentAccount(long userId) {
        return jdbcTemplate.query(
                """
                SELECT a.id, a.account_number, a.currency
                FROM ledger_accounts a
                JOIN account_products p ON p.id = a.product_id
                WHERE a.owner_user_id = ? AND a.kind = 'CUSTOMER' AND p.code = ? AND a.status = 'ACTIVE'
                ORDER BY a.id
                LIMIT 1
                """,
                (resultSet, row) -> new Account(
                        resultSet.getLong("id"), resultSet.getString("account_number"), resultSet.getString("currency")),
                userId,
                PRODUCT).stream().findFirst().orElse(null);
    }

    private boolean hasCashOperation(long accountId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM cash_operations WHERE account_id = ?", Integer.class, accountId);
        return count != null && count > 0;
    }

    private void deposit(Account account, long ownerUserId, long operatorUserId, long vaultId) {
        CashOperationRequest request = new CashOperationRequest(account.id(), startingBalance);
        // The audit log reads its actor from the security context, like for a request.
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new CurrentUser(operatorUserId, Set.of("ADMIN")), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        SecurityContextHolder.setContext(context);
        try {
            depositAsOperator(request, account, ownerUserId, operatorUserId, vaultId);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void depositAsOperator(
            CashOperationRequest request, Account account, long ownerUserId, long operatorUserId, long vaultId) {
        cashTransactions.createCompleted(
                request,
                CashOperationType.DEPOSIT,
                vaultId,
                ownerUserId,
                account.currency(),
                operatorUserId,
                UUID.randomUUID().toString(),
                SCOPE,
                // One key per account: even two seeders at once can't deposit twice.
                "demo-deposit-" + account.id(),
                idempotencyService.hashRequest(request));
    }

    private void writeExport(List<String> lines) {
        try {
            Path parent = exportFile.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(exportFile, lines, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not write the demo customer list to " + exportFile, exception);
        }
    }

    private record Account(long id, String number, String currency) {
    }
}
