package com.bank.management.ledger.account;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ConflictException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.ledger.directory.KycStatus;
import com.bank.management.ledger.directory.UserDirectoryClient;
import com.bank.management.ledger.directory.UserDirectoryStatus;
import com.bank.management.ledger.directory.UserDirectorySummary;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.security.CurrentUserProvider;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
    private final AccountProductRepository productRepository;
    private final LedgerAccountRepository accountRepository;
    private final AccountFreezeService freezeService;
    private final AccountNumberGenerator accountNumberGenerator;
    private final UserDirectoryClient userDirectoryClient;
    private final CurrentUserProvider currentUserProvider;

    public AccountService(
            AccountProductRepository productRepository,
            LedgerAccountRepository accountRepository,
            AccountFreezeService freezeService,
            AccountNumberGenerator accountNumberGenerator,
            UserDirectoryClient userDirectoryClient,
            CurrentUserProvider currentUserProvider) {
        this.productRepository = productRepository;
        this.accountRepository = accountRepository;
        this.freezeService = freezeService;
        this.accountNumberGenerator = accountNumberGenerator;
        this.userDirectoryClient = userDirectoryClient;
        this.currentUserProvider = currentUserProvider;
    }

    @Transactional
    public AccountResponse openForCurrentUser(String productCode) {
        return openForUser(productCode, currentUserProvider.getCurrentUser().userId());
    }

    @Transactional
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

        Instant now = Instant.now();
        LedgerAccount account = new LedgerAccount(
                accountNumberGenerator.generateNext(),
                product,
                userId,
                user.displayName(),
                now);
        return AccountResponse.from(accountRepository.saveAndFlush(account));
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
}
