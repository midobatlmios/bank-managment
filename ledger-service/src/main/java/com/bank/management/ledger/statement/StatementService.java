package com.bank.management.ledger.statement;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.web.BankDateRange;
import com.bank.management.common.web.page.PageResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Account statements (DESIGN §8.3). Read-only. */
@Service
public class StatementService {
    /**
     * An export has no paging, so it is limited by dates instead: at most about a year at once.
     * Without a limit one request could load an account's whole history into memory.
     */
    static final long MAX_EXPORT_DAYS = 366;

    /** Field names of Posting, used by Spring Data to build ORDER BY. Newest first; id breaks ties. */
    private static final Sort NEWEST_FIRST =
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final LedgerAccountRepository accountRepository;
    private final StatementRepository statementRepository;
    private final ZoneId businessZone;

    public StatementService(
            LedgerAccountRepository accountRepository,
            StatementRepository statementRepository,
            @Value("${banking.business-time-zone}") String businessZone) {
        this.accountRepository = accountRepository;
        this.statementRepository = statementRepository;
        this.businessZone = ZoneId.of(businessZone);
    }

    @Transactional(readOnly = true)
    public PageResponse<StatementLine> page(
            long accountId,
            CurrentUser currentUser,
            LocalDate from,
            LocalDate to,
            int page,
            int size) {
        requireCanRead(accountId, currentUser);
        BankDateRange range = BankDateRange.of(from, to, businessZone);
        return PageResponse.from(
                statementRepository.findPage(
                        accountId, range.start(), range.end(), PageRequest.of(page, size, NEWEST_FIRST)),
                line -> line);
    }

    @Transactional(readOnly = true)
    public List<StatementLine> export(long accountId, CurrentUser currentUser, LocalDate from, LocalDate to) {
        requireCanRead(accountId, currentUser);
        if (from == null || to == null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "from and to are required for an export");
        }
        BankDateRange range = BankDateRange.of(from, to, businessZone);
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_EXPORT_DAYS) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "an export can cover at most " + MAX_EXPORT_DAYS + " days");
        }
        return statementRepository.findAllOldestFirst(accountId, range.start(), range.end());
    }

    ZoneId businessZone() {
        return businessZone;
    }

    /**
     * Owner or staff, customer accounts only. Everyone else (and system accounts, which have
     * no cached balance and no balance_after) gets the same 404 as a missing account (§6.4).
     * Also used by {@link BalanceHistoryService}, so both reads answer the same people.
     */
    LedgerAccount requireCanRead(long accountId, CurrentUser currentUser) {
        boolean staff = currentUser.hasRole("EMPLOYEE") || currentUser.hasRole("ADMIN");
        return accountRepository.findCustomerAccountById(accountId)
                .filter(account -> staff || account.getOwnerUserId() == currentUser.userId())
                .orElseThrow(() -> new NotFoundException("Account not found"));
    }
}
