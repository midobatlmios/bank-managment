package com.bank.management.ledger.account;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.bank.management.common.web.page.PageResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Accounts")
@RequestMapping("/api/accounts")
public class AccountController {
    private final AccountService accountService;
    private final AccountLifecycleService lifecycleService;
    private final AccountSearchService searchService;

    public AccountController(
            AccountService accountService,
            AccountLifecycleService lifecycleService,
            AccountSearchService searchService) {
        this.accountService = accountService;
        this.lifecycleService = lifecycleService;
        this.searchService = searchService;
    }

    /** A POST, not a GET, so the filters can grow without a long query string (DESIGN §8.3). */
    @PostMapping("/search")
    @PreAuthorize("hasAnyRole('EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Search customer accounts (staff)")
    public PageResponse<AccountSearchResult> search(@Valid @RequestBody AccountSearchRequest request) {
        return searchService.search(request);
    }

    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Open an account for myself (customer)")
    public AccountResponse open(@Valid @RequestBody OpenAccountRequest request) {
        return accountService.openForCurrentUser(request.productCode());
    }

    @PostMapping("/for-user/{userId}")
    @PreAuthorize("hasRole('EMPLOYEE')")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Open an account for a customer (employee)")
    public AccountResponse openForUser(
            @PathVariable long userId,
            @Valid @RequestBody OpenAccountRequest request) {
        return accountService.openForUser(request.productCode(), userId);
    }

    @GetMapping("/my")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "List my accounts")
    public List<AccountResponse> findMyAccounts() {
        return accountService.findMyAccounts();
    }

    /**
     * Any logged-in user (DESIGN §8.3). {@code required = false} so a missing number reaches
     * the service and gets the same 400 VALIDATION_FAILED body as a wrong one.
     * Rate limiting (20/min per user) is added at the gateway in task 3.13.
     */
    @GetMapping("/lookup")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Check an account number before paying it")
    public AccountLookupResponse lookup(@RequestParam(name = "number", required = false) String number) {
        return accountService.lookup(number);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Get one account (owner or staff)")
    public AccountResponse findById(@PathVariable long id) {
        return accountService.findById(id);
    }

    @PutMapping("/{id}/limits")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Change an account's limits (admin)")
    public AccountResponse changeLimits(@PathVariable long id, @Valid @RequestBody ChangeLimitsRequest request) {
        return lifecycleService.changeLimits(id, request);
    }

    /** Owner (a CUSTOMER) or an EMPLOYEE; the service checks ownership. */
    @PostMapping("/{id}/close")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'EMPLOYEE')")
    @Operation(summary = "Close an account with balance 0 (owner or employee)")
    public AccountResponse close(@PathVariable long id) {
        return lifecycleService.close(id);
    }
}
