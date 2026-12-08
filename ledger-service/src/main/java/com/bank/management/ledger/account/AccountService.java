package com.bank.management.ledger.account;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ConflictException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.core.mask.Mask;
import com.bank.management.ledger.directory.KycStatus;
import com.bank.management.ledger.directory.UserDirectoryClient;
import com.bank.management.ledger.directory.UserDirectoryStatus;
import com.bank.management.ledger.directory.UserDirectorySummary;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.common.web.outbox.OutboxService;
import com.bank.management.ledger.security.CurrentUserProvider;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AccountService {
    private final AccountProductRepository productRepository;
    private final LedgerAccountRepository accountRepository;
    private final AccountFreezeService freezeService;
    private final AccountNumberGenerator accountNumberGenerator;
    private final UserDirectoryClient userDirectoryClient;
    private final CurrentUserProvider currentUserProvider;
    private final OutboxService outboxService;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public AccountService(
            AccountProductRepository productRepository,
            LedgerAccountRepository accountRepository,
            AccountFreezeService freezeService,
            AccountNumberGenerator accountNumberGenerator,
            UserDirectoryClient userDirectoryClient,
            CurrentUserProvider currentUserProvider,
            OutboxService outboxService,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
        this.productRepository = productRepository;
        this.accountRepository = accountRepository;
        this.freezeService = freezeService;
        this.accountNumberGenerator = accountNumberGenerator;
        this.userDirectoryClient = userDirectoryClient;
        this.currentUserProvider = currentUserProvider;
        this.outboxService = outboxService;
    }

    public AccountResponse openForCurrentUser(String productCode) {
        return openForUser(productCode, currentUserProvider.getCurrentUser().userId());
    }

    /**
     * Two steps: ask auth-service about the user, then open the account in one transaction.
     *
     * <p>No {@code @Transactional} here on purpose: the first step is a network call, and a
     * transaction would hold a database connection while we wait for it. Hence the
     * TransactionTemplate around the second step only ({@code @Transactional} on a private method
     * called from this class would do nothing).
     */
    public AccountResponse openForUser(String productCode, long userId) {
        if (userId <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "userId must be positive");
        }

        UserDirectorySummary user = userDirectoryClient.getSummary(userId);
        if (user == null || user.id() != userId) {
            throw new IllegalStateException("User directory returned an invalid summary");
        }
        if (user.status() != UserDirectoryStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "User is not active");
        }
        if (user.kycStatus() != KycStatus.VERIFIED) {
            throw new BusinessException(ErrorCode.KYC_NOT_VERIFIED, "User KYC is not verified");
        }
        return transaction.execute(status -> open(productCode, user));
    }

    private AccountResponse open(String productCode, UserDirectorySummary user) {
        long userId = user.id();
        AccountProduct product = productRepository.findByCodeForUpdate(productCode)
                .orElseThrow(() -> new NotFoundException("Account product not found"));
        if (!product.getActive()) {
            throw new ConflictException("Account product is inactive");
        }

        long existingAccounts = accountRepository.countCustomerAccountsForOwnerAndProduct(
                userId,
                product.getId());
        if (existingAccounts >= product.getMaxAccountsPerUser()) {
            throw new ConflictException("User has reached the account limit for this product");
        }

        Instant now = Instant.now(clock);
        LedgerAccount account = new LedgerAccount(
                accountNumberGenerator.generateNext(),
                product,
                userId,
                user.displayName(),
                now);
        LedgerAccount saved = accountRepository.saveAndFlush(account);
        // Same transaction as the account row: either both exist or neither does (DESIGN §5.4).
        outboxService.add(new EventEnvelope<>(
                UUID.randomUUID(),
                "account.opened",
                1,
                now,
                "ledger-service",
                "account:" + saved.getId(),
                saved.getVersion(),
                new AccountOpenedEvent(
                        saved.getId(),
                        userId,
                        Mask.accountNumber(saved.getAccountNumber()),
                        product.getCode())));
        return AccountResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> findMyAccounts() {
        long userId = currentUserProvider.getCurrentUser().userId();
        return accountRepository.findAllByOwnerUserIdAndKindOrderByIdAsc(userId, AccountKind.CUSTOMER)
                .stream()
                .map(account -> AccountResponse.from(
                        account,
                        freezeService.isFrozen(account.getId()),
                        List.of()))
                .toList();
    }

    @Transactional(readOnly = true)
    public AccountResponse findById(long id) {
        CurrentUser currentUser = currentUserProvider.getCurrentUser();
        LedgerAccount account = accountRepository.findCustomerAccountById(id)
                .orElseThrow(() -> new NotFoundException("Account not found"));
        boolean owner = account.getOwnerUserId() == currentUser.userId();
        boolean staff = currentUser.hasRole("EMPLOYEE") || currentUser.hasRole("ADMIN");
        if (!owner && !staff) {
            throw new NotFoundException("Account not found");
        }
        boolean frozen = freezeService.isFrozen(account.getId());
        List<AccountFreezeResponse> activeFreezes = staff
                ? freezeService.activeFreezes(account.getId())
                : List.of();
        return AccountResponse.from(account, frozen, activeFreezes);
    }

    /**
     * Any logged-in user may look up an account number before paying it (DESIGN §8.3).
     *
     * <p>400 first, then 404. A number that fails the format or the mod-97 check key (§8.2)
     * is a typo, and telling the user "invalid number" helps them fix it. It reveals nothing,
     * because anyone can compute a check key. A number that is valid but not an ACTIVE account
     * (missing or CLOSED) always gets the same 404, so nobody can tell which closed numbers exist.
     */
    @Transactional(readOnly = true)
    public AccountLookupResponse lookup(String accountNumber) {
        if (!accountNumberGenerator.isValid(accountNumber)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "number must be a valid 24-digit account number of this bank");
        }
        return accountRepository.findCustomerAccountByAccountNumber(accountNumber)
                .filter(account -> account.getStatus() == AccountStatus.ACTIVE)
                .map(AccountLookupResponse::from)
                .orElseThrow(() -> new NotFoundException("Account not found"));
    }
}
