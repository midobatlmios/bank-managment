package com.bank.management.ledger.account;

import com.bank.management.common.web.page.PageResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountSearchService {
    static final int DEFAULT_PAGE_SIZE = 20;

    private final AccountSearchRepository searchRepository;

    public AccountSearchService(AccountSearchRepository searchRepository) {
        this.searchRepository = searchRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<AccountSearchResult> search(AccountSearchRequest request) {
        // Default: newest accounts first. The id is always added last, so rows with the
        // same balance or date keep a fixed order and paging never shows a row twice.
        String sortBy = request.sortBy() == null ? "openedAt" : request.sortBy();
        Sort.Direction direction = request.direction() == null
                ? (request.sortBy() == null ? Sort.Direction.DESC : Sort.Direction.ASC)
                : request.direction();
        Sort sort = Sort.by(new Sort.Order(direction, sortBy), new Sort.Order(direction, "id"));

        return PageResponse.from(
                searchRepository.search(
                        request.accountNumber(),
                        request.ownerUserId(),
                        request.status(),
                        request.productCode(),
                        request.frozen(),
                        request.minBalance(),
                        request.maxBalance(),
                        PageRequest.of(
                                request.page() == null ? 0 : request.page(),
                                request.size() == null ? DEFAULT_PAGE_SIZE : request.size(),
                                sort)),
                row -> row);
    }
}
