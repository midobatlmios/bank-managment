package com.bank.management.ledger.account;

import java.math.BigInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AccountNumberGenerator {
    private static final long MAX_SEQUENCE = 9_999_999_999_999_999L;

    private final JdbcTemplate jdbcTemplate;
    private final String bankCode;
    private final String branchCode;

    public AccountNumberGenerator(
            JdbcTemplate jdbcTemplate,
            @Value("${banking.bank-code:127}") String bankCode,
            @Value("${banking.branch-code:001}") String branchCode) {
        this.jdbcTemplate = jdbcTemplate;
        this.bankCode = validateThreeDigits(bankCode, "bank");
        this.branchCode = validateThreeDigits(branchCode, "branch");
    }

    @Transactional
    public String generateNext() {
        Long sequence = jdbcTemplate.queryForObject(
                "SELECT next_value FROM account_number_seq WHERE id = 1 FOR UPDATE",
                Long.class);
        if (sequence == null || sequence < 1 || sequence > MAX_SEQUENCE) {
            throw new IllegalStateException("Account number sequence is unavailable");
        }

        String accountNumber = generate(sequence);
        if (sequence < MAX_SEQUENCE) {
            int updated = jdbcTemplate.update(
                    "UPDATE account_number_seq SET next_value = ? WHERE id = 1",
                    sequence + 1);
            if (updated != 1) {
                throw new IllegalStateException("Account number sequence is unavailable");
            }
        }
        return accountNumber;
    }

    public String generate(long sequence) {
        if (sequence < 1 || sequence > MAX_SEQUENCE) {
            throw new IllegalArgumentException("Account number sequence is out of range");
        }

        String sequencePart = String.format("%016d", sequence);
        String base = bankCode + branchCode + sequencePart;
        int checkKey = 97 - new BigInteger(base).mod(BigInteger.valueOf(97)).intValue();
        return base + String.format("%02d", checkKey);
    }

    public boolean isValid(String accountNumber) {
        if (accountNumber == null
                || accountNumber.length() != 24
                || !accountNumber.matches("\\d{24}")
                || !accountNumber.startsWith(bankCode + branchCode)) {
            return false;
        }

        String base = accountNumber.substring(0, 22);
        int suppliedKey;
        try {
            suppliedKey = Integer.parseInt(accountNumber.substring(22));
        } catch (NumberFormatException exception) {
            return false;
        }
        int expectedKey = 97 - new BigInteger(base).mod(BigInteger.valueOf(97)).intValue();
        return suppliedKey == expectedKey;
    }

    private String validateThreeDigits(String value, String name) {
        if (value == null || !value.matches("\\d{3}")) {
            throw new IllegalArgumentException(name + " code must contain exactly three digits");
        }
        return value;
    }
}
