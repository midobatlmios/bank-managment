package com.bank.management.ledger.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "account_products")
public class AccountProduct {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "monthly_fee", nullable = false, precision = 19, scale = 2)
    private BigDecimal monthlyFee;

    @Column(name = "annual_interest_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal annualInterestRate;

    @Column(name = "default_overdraft_limit", nullable = false, precision = 19, scale = 2)
    private BigDecimal defaultOverdraftLimit;

    @Column(name = "default_daily_transfer_limit", nullable = false, precision = 19, scale = 2)
    private BigDecimal defaultDailyTransferLimit;

    @Column(name = "default_per_transfer_limit", nullable = false, precision = 19, scale = 2)
    private BigDecimal defaultPerTransferLimit;

    @Column(name = "max_accounts_per_user", nullable = false)
    private Integer maxAccountsPerUser;

    @Column(nullable = false)
    private Boolean active;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AccountProduct() {
    }

    public AccountProduct(
            String code,
            String name,
            BigDecimal monthlyFee,
            BigDecimal annualInterestRate,
            BigDecimal defaultOverdraftLimit,
            BigDecimal defaultDailyTransferLimit,
            BigDecimal defaultPerTransferLimit,
            Integer maxAccountsPerUser,
            boolean active,
            Instant timestamp) {
        this.code = code;
        update(
                name,
                monthlyFee,
                annualInterestRate,
                defaultOverdraftLimit,
                defaultDailyTransferLimit,
                defaultPerTransferLimit,
                maxAccountsPerUser,
                active,
                timestamp);
        this.createdAt = timestamp;
    }

    public void update(
            String name,
            BigDecimal monthlyFee,
            BigDecimal annualInterestRate,
            BigDecimal defaultOverdraftLimit,
            BigDecimal defaultDailyTransferLimit,
            BigDecimal defaultPerTransferLimit,
            Integer maxAccountsPerUser,
            boolean active,
            Instant timestamp) {
        this.name = name;
        this.monthlyFee = monthlyFee;
        this.annualInterestRate = annualInterestRate;
        this.defaultOverdraftLimit = defaultOverdraftLimit;
        this.defaultDailyTransferLimit = defaultDailyTransferLimit;
        this.defaultPerTransferLimit = defaultPerTransferLimit;
        this.maxAccountsPerUser = maxAccountsPerUser;
        this.active = active;
        this.updatedAt = timestamp;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public Long getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getMonthlyFee() {
        return monthlyFee;
    }

    public BigDecimal getAnnualInterestRate() {
        return annualInterestRate;
    }

    public BigDecimal getDefaultOverdraftLimit() {
        return defaultOverdraftLimit;
    }

    public BigDecimal getDefaultDailyTransferLimit() {
        return defaultDailyTransferLimit;
    }

    public BigDecimal getDefaultPerTransferLimit() {
        return defaultPerTransferLimit;
    }

    public Integer getMaxAccountsPerUser() {
        return maxAccountsPerUser;
    }

    public Boolean getActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
