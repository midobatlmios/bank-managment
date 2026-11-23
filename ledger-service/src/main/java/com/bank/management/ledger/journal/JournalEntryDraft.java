package com.bank.management.ledger.journal;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record JournalEntryDraft(
        String type,
        String source,
        String sourceRef,
        String currency,
        String description,
        List<PostingLine> lines) {
    public JournalEntryDraft {
        requireText(type, "type", 20);
        requireText(source, "source", 20);
        requireText(sourceRef, "sourceRef", 100);
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("currency must be a three-letter uppercase code");
        }
        if (description != null && description.length() > 255) {
            throw new IllegalArgumentException("description must not exceed 255 characters");
        }
        Objects.requireNonNull(lines, "lines");
        if (lines.size() < 2) {
            throw new IllegalArgumentException("a journal entry must have at least two posting lines");
        }
        if (lines.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("posting lines must not contain null");
        }
        lines = List.copyOf(lines);

        BigDecimal debits = BigDecimal.ZERO;
        BigDecimal credits = BigDecimal.ZERO;
        for (PostingLine line : lines) {
            if (line.direction() == PostingDirection.DEBIT) {
                debits = debits.add(line.amount());
            } else {
                credits = credits.add(line.amount());
            }
        }
        if (debits.compareTo(credits) != 0) {
            throw new IllegalArgumentException("journal entry debits must equal credits");
        }
    }

    public void validateAccountCurrencies(Map<Long, String> accountCurrencies) {
        Objects.requireNonNull(accountCurrencies, "accountCurrencies");
        for (PostingLine line : lines) {
            String accountCurrency = accountCurrencies.get(line.accountId());
            if (!currency.equals(accountCurrency)) {
                throw new IllegalArgumentException(
                        "all posting accounts must use the journal entry currency");
            }
        }
    }

    private static void requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException(
                    field + " must be non-blank and at most " + maxLength + " characters");
        }
    }
}
