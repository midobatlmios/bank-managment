package com.bank.management.ledger.transfer;

import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.web.BankDateRange;
import com.bank.management.common.web.page.PageResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reading transfers (DESIGN §8.3). Nothing here changes data. */
@Service
public class TransferQueryService {
    static final int DEFAULT_PAGE_SIZE = 20;

    /** Newest first; id breaks ties so paging is stable when two rows share a timestamp. */
    private static final Sort NEWEST_FIRST =
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final TransferRepository transferRepository;
    private final ZoneId businessZone;

    public TransferQueryService(
            TransferRepository transferRepository,
            @Value("${banking.business-time-zone}") String businessZone) {
        this.transferRepository = transferRepository;
        this.businessZone = ZoneId.of(businessZone);
    }

    /** Owner or staff. Anyone else gets 404, the same as a missing id (§6.4). */
    @Transactional(readOnly = true)
    public TransferResponse findById(long id, CurrentUser currentUser) {
        return visibleTo(currentUser, transferRepository.findById(id));
    }

    /** The same rule, for the link in a notification, which knows only the reference (task 7B.12). */
    @Transactional(readOnly = true)
    public TransferResponse findByReference(String reference, CurrentUser currentUser) {
        return visibleTo(currentUser, transferRepository.findByReference(reference));
    }

    private static TransferResponse visibleTo(CurrentUser currentUser, Optional<Transfer> found) {
        return found
                .filter(transfer -> isStaff(currentUser) || transfer.getUserId() == currentUser.userId())
                .map(TransferResponse::from)
                .orElseThrow(() -> new NotFoundException("Transfer not found"));
    }

    /** The customer's own transfers. The user id always comes from the login, never the request. */
    @Transactional(readOnly = true)
    public PageResponse<TransferResponse> findMine(
            long userId,
            TransferStatus status,
            LocalDate from,
            LocalDate to,
            int page,
            int size) {
        return search(userId, null, status, from, to, page, size);
    }

    @Transactional(readOnly = true)
    public PageResponse<TransferResponse> search(TransferSearchRequest request) {
        return search(
                request.userId(),
                request.accountId(),
                request.status(),
                request.from(),
                request.to(),
                request.page() == null ? 0 : request.page(),
                request.size() == null ? DEFAULT_PAGE_SIZE : request.size());
    }

    private PageResponse<TransferResponse> search(
            Long userId,
            Long accountId,
            TransferStatus status,
            LocalDate from,
            LocalDate to,
            int page,
            int size) {
        BankDateRange range = BankDateRange.of(from, to, businessZone);
        return PageResponse.from(
                transferRepository.search(
                        userId, accountId, status, range.start(), range.end(),
                        PageRequest.of(page, size, NEWEST_FIRST)),
                TransferResponse::from);
    }

    private static boolean isStaff(CurrentUser user) {
        return user.hasRole("EMPLOYEE") || user.hasRole("ADMIN");
    }
}
