package com.bank.management.ledger.journal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * A journal entry with its postings, for staff (EMPLOYEE, ADMIN), so internal ids are fine
 * here (DESIGN §12). {@code reversedByEntryId} is set once the entry has been reversed.
 */
public record JournalEntryResponse(
        long id,
        String reference,
        String type,
        String source,
        String sourceRef,
        String currency,
        String description,
        Long reversesEntryId,
        Long reversedByEntryId,
        Long createdBy,
        Instant createdAt,
        List<Line> postings) {

    public record Line(long accountId, PostingDirection direction, BigDecimal amount, BigDecimal balanceAfter) {
    }

    static JournalEntryResponse from(JournalEntry entry, List<Posting> postings, Long reversedByEntryId) {
        return new JournalEntryResponse(
                entry.getId(),
                entry.getReference(),
                entry.getType(),
                entry.getSource(),
                entry.getSourceRef(),
                entry.getCurrency(),
                entry.getDescription(),
                entry.getReversesEntryId(),
                reversedByEntryId,
                entry.getCreatedBy(),
                entry.getCreatedAt(),
                postings.stream()
                        .map(posting -> new Line(
                                posting.getAccount().getId(),
                                posting.getDirection(),
                                posting.getAmount(),
                                posting.getBalanceAfter()))
                        .toList());
    }
}
