package com.bank.management.ledger.account;

import com.bank.management.common.core.error.ConflictException;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.core.error.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {
    private final AccountProductRepository repository;
    private final Clock clock;

    public ProductService(AccountProductRepository repository, Clock clock) {
        this.clock = clock;
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> findActive() {
        return repository.findAll().stream()
                .filter(AccountProduct::getActive)
                .map(ProductResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> findAll() {
        return repository.findAll().stream()
                .map(ProductResponse::from)
                .toList();
    }

    @Transactional
    public ProductResponse create(ProductRequest request) {
        validateLimits(request);
        if (repository.findByCode(request.code()).isPresent()) {
            throw new ConflictException("An account product with this code already exists");
        }

        Instant now = Instant.now(clock);
        AccountProduct product = new AccountProduct(
                request.code(),
                request.name(),
                request.monthlyFee(),
                request.annualInterestRate(),
                request.defaultOverdraftLimit(),
                request.defaultDailyTransferLimit(),
                request.defaultPerTransferLimit(),
                request.maxAccountsPerUser(),
                request.active(),
                now);
        try {
            return ProductResponse.from(repository.saveAndFlush(product));
        } catch (DataIntegrityViolationException exception) {
            throw new ConflictException("An account product with this code already exists");
        }
    }

    @Transactional
    public ProductResponse update(Long id, ProductRequest request) {
        validateLimits(request);
        AccountProduct product = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Account product not found"));

        if (!product.getCode().equals(request.code())
                && repository.findByCode(request.code()).isPresent()) {
            throw new ConflictException("An account product with this code already exists");
        }

        Instant now = Instant.now(clock);
        AccountProduct replacement = copyWithCode(
                product,
                request.code(),
                request,
                now);
        try {
            return ProductResponse.from(repository.saveAndFlush(replacement));
        } catch (DataIntegrityViolationException exception) {
            throw new ConflictException("An account product with this code already exists");
        }
    }

    @Transactional
    public ProductResponse deactivate(Long id) {
        return setActive(id, false);
    }

    /** The product keeps its fees and limits. Activating an active product changes nothing. */
    @Transactional
    public ProductResponse activate(Long id) {
        return setActive(id, true);
    }

    private ProductResponse setActive(Long id, boolean active) {
        AccountProduct product = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Account product not found"));
        product.update(
                product.getName(),
                product.getMonthlyFee(),
                product.getAnnualInterestRate(),
                product.getDefaultOverdraftLimit(),
                product.getDefaultDailyTransferLimit(),
                product.getDefaultPerTransferLimit(),
                product.getMaxAccountsPerUser(),
                active,
                Instant.now(clock));
        return ProductResponse.from(repository.save(product));
    }

    private AccountProduct copyWithCode(
            AccountProduct product,
            String code,
            ProductRequest request,
            Instant timestamp) {
        product.setCode(code);
        product.update(
                request.name(),
                request.monthlyFee(),
                request.annualInterestRate(),
                request.defaultOverdraftLimit(),
                request.defaultDailyTransferLimit(),
                request.defaultPerTransferLimit(),
                request.maxAccountsPerUser(),
                request.active(),
                timestamp);
        return product;
    }

    private void validateLimits(ProductRequest request) {
        if (request.defaultPerTransferLimit()
                .compareTo(request.defaultDailyTransferLimit()) > 0) {
            throw new ValidationException(
                    "default per-transfer limit must not exceed the default daily transfer limit");
        }
    }
}
