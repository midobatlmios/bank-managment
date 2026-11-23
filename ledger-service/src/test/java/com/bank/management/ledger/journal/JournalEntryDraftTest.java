package com.bank.management.ledger.journal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JournalEntryDraftTest {
    @Test
    void acceptsBalancedDraftAndKeepsLinesImmutable() {
        JournalEntryDraft draft = validDraft();

        assertEquals(2, draft.lines().size());
        assertThrows(
                UnsupportedOperationException.class,
                () -> draft.lines().add(new PostingLine(
                        3,
                        PostingDirection.DEBIT,
                        new BigDecimal("1.00"))));
    }

    @Test
    void requiresAtLeastTwoLines() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new JournalEntryDraft(
                        "DEPOSIT",
                        "CASH_DESK",
                        "cash-1",
                        "MAD",
                        null,
                        List.of(new PostingLine(
                                1,
                                PostingDirection.DEBIT,
                                new BigDecimal("10.00")))));
    }

    @Test
    void requiresDebitsToEqualCredits() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new JournalEntryDraft(
                        "DEPOSIT",
                        "CASH_DESK",
                        "cash-1",
                        "MAD",
                        null,
                        List.of(
                                new PostingLine(
                                        1,
                                        PostingDirection.DEBIT,
                                        new BigDecimal("10.00")),
                                new PostingLine(
                                        2,
                                        PostingDirection.CREDIT,
                                        new BigDecimal("9.99")))));
    }

    @Test
    void postingAmountsMustBePositiveAndHaveAtMostTwoDecimals() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new PostingLine(
                        1,
                        PostingDirection.DEBIT,
                        BigDecimal.ZERO));
        assertThrows(
                IllegalArgumentException.class,
                () -> new PostingLine(
                        1,
                        PostingDirection.DEBIT,
                        new BigDecimal("-0.01")));
        assertThrows(
                IllegalArgumentException.class,
                () -> new PostingLine(
                        1,
                        PostingDirection.DEBIT,
                        new BigDecimal("1.001")));
    }

    @Test
    void postingAmountsMustFitDatabasePrecision() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new PostingLine(
                        1,
                        PostingDirection.DEBIT,
                        new BigDecimal("100000000000000000.00")));
    }

    @Test
    void allPostingAccountsMustUseTheEntryCurrency() {
        JournalEntryDraft draft = validDraft();

        draft.validateAccountCurrencies(Map.of(1L, "MAD", 2L, "MAD"));
        assertThrows(
                IllegalArgumentException.class,
                () -> draft.validateAccountCurrencies(Map.of(1L, "MAD", 2L, "USD")));
        assertThrows(
                IllegalArgumentException.class,
                () -> draft.validateAccountCurrencies(Map.of(1L, "MAD")));
    }

    @Test
    void requiresValidEntryFieldsAndCurrency() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new JournalEntryDraft(
                        "TRANSFER",
                        "TRANSFER",
                        "ref-1",
                        "MAd",
                        null,
                        validDraft().lines()));
        assertThrows(
                IllegalArgumentException.class,
                () -> new JournalEntryDraft(
                        " ",
                        "TRANSFER",
                        "ref-1",
                        "MAD",
                        null,
                        validDraft().lines()));
    }

    private JournalEntryDraft validDraft() {
        return new JournalEntryDraft(
                "TRANSFER",
                "TRANSFER",
                "ref-1",
                "MAD",
                "Test transfer",
                List.of(
                        new PostingLine(
                                1,
                                PostingDirection.DEBIT,
                                new BigDecimal("12.34")),
                        new PostingLine(
                                2,
                                PostingDirection.CREDIT,
                                new BigDecimal("12.34"))));
    }
}
