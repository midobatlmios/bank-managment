package com.bank.management.ledger.demo;

import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.account.AccountLifecycleService;
import com.bank.management.ledger.account.AccountService;
import com.bank.management.ledger.account.ChangeLimitsRequest;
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
 * and a starting cash deposit, its daily transfer limit is raised for the load tests, and the list is
 * written to a CSV for the k6 scripts.
 *
 * <p><b>Through the normal services, not SQL.</b> The account is opened by {@link AccountService} (which
 * asks auth whether the user is VERIFIED), the money comes in as a real cash deposit from the vault, posted
 * by PostingService. So the demo data obeys every rule, and reconciliation stays OK.
 *
 * <p><b>Daily limit.</b> The CURRENT product allows 5,000.00 a day: about 200 test transfers, then every
 * transfer fails with DAILY_LIMIT_EXCEEDED. The first k6 run found it (21,282 of 39,624 transfers): the
 * load tests then measured cheap refusals, not payments. The admin's normal limit change (audited) raises
 * it to {@code banking.demo.daily-transfer-limit}; the per-transfer limit and overdraft stay as they are.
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
    private final AccountLifecycleService lifecycleService;
    private final LedgerAccountRepository accountRepository;
    private final CashOperationTransactionService cashTransactions;
    private final IdempotencyService idempotencyService;
    private final JdbcTemplate jdbcTemplate;
    private final BigDecimal startingBalance;
    private final BigDecimal dailyTransferLimit;
    private final Path exportFile;
    private final boolean seedOnStartup;

    public DemoDataSeeder(
            DemoCustomerSource source,
            AccountService accountService,
            AccountLifecycleService lifecycleService,
            LedgerAccountRepository accountRepository,
            CashOperationTransactionService cashTransactions,
            IdempotencyService idempotencyService,
            JdbcTemplate jdbcTemplate,
            @Value("${banking.demo.starting-balance:10000.00}") BigDecimal startingBalance,
            @Value("${banking.demo.daily-transfer-limit:1000000.00}") BigDecimal dailyTransferLimit,
            @Value("${banking.demo.export-file:load-tests/data/demo-customers.csv}") Path exportFile,
            @Value("${banking.demo.seed-on-startup:true}") boolean seedOnStartup) {
        this.source = source;
        this.accountService = accountService;
        this.lifecycleService = lifecycleService;
        this.accountRepository = accountRepository;
        this.cashTransactions = cashTransactions;
        this.idempotencyService = idempotencyService;
        this.jdbcTemplate = jdbcTemplate;
        this.startingBalance = startingBalance;
        this.dailyTransferLimit = dailyTransferLimit;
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
    public record Result(int customers, int accountsOpened, int depositsMade, int limitsRaised, Path exportFile) {
    }

    public Result seed() {
        DemoCustomers demo = source.fetch();
        LedgerAccount vault = accountRepository.findBySystemCode(CASH_VAULT)
                .orElseThrow(() -> new IllegalStateException(CASH_VAULT + " system account is missing"));

        int opened = 0;
        int deposited = 0;
        int raised = 0;
        List<String> lines = new ArrayList<>();
        lines.add("email,userId,accountId,accountNumber");
        for (DemoCustomers.Customer customer : demo.customers()) {
            Account account = findCurrentAccount(customer.userId());
            if (account == null) {
                accountService.openForUser(PRODUCT, customer.userId());
                account = findCurrentAccount(customer.userId());
                opened++;
            }
            if (!hasCashOperation(account.id())) {
                Account toFill = account;
                asOperator(demo.operatorUserId(),
                        () -> deposit(toFill, customer.userId(), demo.operatorUserId(), vault.getId()));
                deposited++;
            }
            if (account.dailyTransferLimit().compareTo(dailyTransferLimit) != 0) {
                Account toRaise = account;
                asOperator(demo.operatorUserId(), () -> lifecycleService.changeLimits(toRaise.id(),
                        new ChangeLimitsRequest(dailyTransferLimit, toRaise.perTransferLimit(), toRaise.overdraftLimit())));
                raised++;
            }
            lines.add(customer.email() + "," + customer.userId() + "," + account.id() + "," + account.number());
            if ((opened + deposited) > 0 && (opened + deposited) % 200 == 0) {
                LOGGER.info("Demo data: {} accounts opened, {} deposits so far", opened, deposited);
            }
        }
        writeExport(lines);
        LOGGER.info("Demo data ready: {} customers, {} accounts opened, {} deposits of {} and {} daily limits raised "
                        + "now; list in {}",
                demo.customers().size(), opened, deposited, startingBalance, raised, exportFile.toAbsolutePath());
        return new Result(demo.customers().size(), opened, deposited, raised, exportFile);
    }

    private Account findCurrentAccount(long userId) {
        return jdbcTemplate.query(
                """
                SELECT a.id, a.account_number, a.currency, a.daily_transfer_limit, a.per_transfer_limit,
                       a.overdraft_limit
                FROM ledger_accounts a
                JOIN account_products p ON p.id = a.product_id
                WHERE a.owner_user_id = ? AND a.kind = 'CUSTOMER' AND p.code = ? AND a.status = 'ACTIVE'
                ORDER BY a.id
                LIMIT 1
                """,
                (resultSet, row) -> new Account(
                        resultSet.getLong("id"),
                        resultSet.getString("account_number"),
                        resultSet.getString("currency"),
                        resultSet.getBigDecimal("daily_transfer_limit"),
                        resultSet.getBigDecimal("per_transfer_limit"),
                        resultSet.getBigDecimal("overdraft_limit")),
                userId,
                PRODUCT).stream().findFirst().orElse(null);
    }

    private boolean hasCashOperation(long accountId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM cash_operations WHERE account_id = ?", Integer.class, accountId);
        return count != null && count > 0;
    }

    /** Runs as the admin: the audit log reads its actor from the security context, like for a request. */
    private static void asOperator(long operatorUserId, Runnable action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new CurrentUser(operatorUserId, Set.of("ADMIN")), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        SecurityContextHolder.setContext(context);
        try {
            action.run();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void deposit(Account account, long ownerUserId, long operatorUserId, long vaultId) {
        CashOperationRequest request = new CashOperationRequest(account.id(), startingBalance);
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

    private record Account(
            long id,
            String number,
            String currency,
            BigDecimal dailyTransferLimit,
            BigDecimal perTransferLimit,
            BigDecimal overdraftLimit) {
    }
}
