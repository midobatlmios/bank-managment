package com.bank.management.ledger.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "ledger_accounts")
public class LedgerAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_number", length = 24)
    private String accountNumber;

    @Column(name = "system_code", length = 40)
    private String systemCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AccountKind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AccountType type;

    @Column(name = "owner_user_id")
    private Long ownerUserId;

    @Column(name = "owner_display_name", length = 60)
    private String ownerDisplayName;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id")
    private AccountProduct product;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balance;

    @Column(name = "overdraft_limit", nullable = false, precision = 19, scale = 2)
    private BigDecimal overdraftLimit;

    @Column(name = "daily_transfer_limit", precision = 19, scale = 2)
    private BigDecimal dailyTransferLimit;

    @Column(name = "per_transfer_limit", precision = 19, scale = 2)
    private BigDecimal perTransferLimit;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AccountStatus status;

    @Column(name = "opened_at", nullable = false)
    private Instant openedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected LedgerAccount() {
    }

    public LedgerAccount(
            String accountNumber,
            AccountProduct product,
            long ownerUserId,
            String ownerDisplayName,
            Instant openedAt) {
        this.accountNumber = accountNumber;
        this.kind = AccountKind.CUSTOMER;
        this.type = AccountType.LIABILITY;
        this.ownerUserId = ownerUserId;
        this.ownerDisplayName = ownerDisplayName;
        this.product = product;
        this.currency = "MAD";
        this.balance = BigDecimal.ZERO;
        this.overdraftLimit = product.getDefaultOverdraftLimit();
        this.dailyTransferLimit = product.getDefaultDailyTransferLimit();
        this.perTransferLimit = product.getDefaultPerTransferLimit();
        this.status = AccountStatus.ACTIVE;
        this.openedAt = openedAt;
        this.version = 0L;
        this.createdAt = openedAt;
        this.updatedAt = openedAt;
    }

    public Long getId() {
        return id;
    }

    public String getAccountNumber() {
        return accountNumber;
    }

    public String getSystemCode() {
        return systemCode;
    }

    public AccountKind getKind() {
        return kind;
    }

    public AccountType getType() {
        return type;
    }

    public Long getOwnerUserId() {
        return ownerUserId;
    }

    public String getOwnerDisplayName() {
        return ownerDisplayName;
    }

    public AccountProduct getProduct() {
        return product;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public BigDecimal getOverdraftLimit() {
        return overdraftLimit;
    }

    public BigDecimal getDailyTransferLimit() {
        return dailyTransferLimit;
    }

    public BigDecimal getPerTransferLimit() {
        return perTransferLimit;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public Instant getOpenedAt() {
        return openedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void applyPostedBalance(BigDecimal newBalance, Instant timestamp) {
        if (kind != AccountKind.CUSTOMER) {
            throw new IllegalStateException("Only customer account balances are cached");
        }
        this.balance = newBalance;
        this.updatedAt = timestamp;
    }

    /**
     * DESIGN §8.4 "Changing limits". Lowering the overdraft below a balance that is already
     * negative is allowed on purpose: nothing is taken back, further debits are just refused
     * (PostingService checks {@code balance - amount >= -overdraftLimit}) until money comes in.
     */
    public void changeLimits(
            BigDecimal dailyTransferLimit,
            BigDecimal perTransferLimit,
            BigDecimal overdraftLimit,
            Instant timestamp) {
        requireCustomer();
        this.dailyTransferLimit = dailyTransferLimit;
        this.perTransferLimit = perTransferLimit;
        this.overdraftLimit = overdraftLimit;
        this.updatedAt = timestamp;
    }

    /** The caller checks the business rules first (§8.4 "Closing"). Nothing is ever deleted. */
    public void close(Instant timestamp) {
        requireCustomer();
        this.status = AccountStatus.CLOSED;
        this.closedAt = timestamp;
        this.updatedAt = timestamp;
    }

    private void requireCustomer() {
        if (kind != AccountKind.CUSTOMER) {
            throw new IllegalStateException("Only customer accounts can be changed this way");
        }
    }
}
