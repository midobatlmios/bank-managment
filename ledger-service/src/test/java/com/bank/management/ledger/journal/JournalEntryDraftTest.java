package com.bank.management.ledger.journal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.ArrayList;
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

    /** One debit can be split over several credits: what matters is the totals. */
    @Test
    void acceptsMoreThanTwoLinesWhenTotalsMatch() {
        JournalEntryDraft draft = draft("MAD", "desc", List.of(
                new PostingLine(1, PostingDirection.DEBIT, new BigDecimal("10.00")),
                new PostingLine(2, PostingDirection.CREDIT, new BigDecimal("4.00")),
                new PostingLine(3, PostingDirection.CREDIT, new BigDecimal("6.00"))));

        assertEquals(3, draft.lines().size());
    }

    /** Debits 10.00, credits 0.00: not balanced, even with two lines. */
    @Test
    void rejectsEntryWithOnlyDebits() {
        assertThrows(IllegalArgumentException.class, () -> draft("MAD", null, List.of(
                new PostingLine(1, PostingDirection.DEBIT, new BigDecimal("5.00")),
                new PostingLine(2, PostingDirection.DEBIT, new BigDecimal("5.00")))));
    }

    /** 10.0 and 10.00 are the same money: the balance check compares values, not scales. */
    @Test
    void balanceCheckIgnoresScale() {
        JournalEntryDraft draft = draft("MAD", null, List.of(
                new PostingLine(1, PostingDirection.DEBIT, new BigDecimal("10.0")),
                new PostingLine(2, PostingDirection.CREDIT, new BigDecimal("10.00"))));

        assertEquals(2, draft.lines().size());
    }

    @Test
    void rejectsMissingOrNullLines() {
        assertThrows(NullPointerException.class, () -> draft("MAD", null, null));
        List<PostingLine> withNull = new ArrayList<>(validDraft().lines());
        withNull.add(null);
        assertThrows(IllegalArgumentException.class, () -> draft("MAD", null, withNull));
    }

    @Test
    void textFieldsHaveTheDatabaseLengths() {
        List<PostingLine> lines = validDraft().lines();
        assertThrows(IllegalArgumentException.class,
                () -> new JournalEntryDraft("T".repeat(21), "TRANSFER", "ref-1", "MAD", null, lines));
        assertThrows(IllegalArgumentException.class,
                () -> new JournalEntryDraft("TRANSFER", null, "ref-1", "MAD", null, lines));
        assertThrows(IllegalArgumentException.class,
                () -> new JournalEntryDraft("TRANSFER", "TRANSFER", "r".repeat(101), "MAD", null, lines));
        assertThrows(IllegalArgumentException.class, () -> draft(null, null, lines));
        assertThrows(IllegalArgumentException.class, () -> draft("MAD", "d".repeat(256), lines));

        // The limits themselves are allowed.
        new JournalEntryDraft("T".repeat(20), "S".repeat(20), "r".repeat(100), "MAD", "d".repeat(255), lines);
    }

    @Test
    void currencyCheckNeedsAMap() {
        assertThrows(NullPointerException.class, () -> validDraft().validateAccountCurrencies(null));
    }

    @Test
    void postingLineNeedsAPositiveAccountIdDirectionAndAmount() {
        assertThrows(IllegalArgumentException.class,
                () -> new PostingLine(0, PostingDirection.DEBIT, BigDecimal.ONE));
        assertThrows(NullPointerException.class, () -> new PostingLine(1, null, BigDecimal.ONE));
        assertThrows(NullPointerException.class, () -> new PostingLine(1, PostingDirection.DEBIT, null));
        // The largest amount DECIMAL(19,2) can hold is accepted.
        new PostingLine(1, PostingDirection.DEBIT, new BigDecimal("99999999999999999.99"));
    }

    private static JournalEntryDraft draft(String currency, String description, List<PostingLine> lines) {
        return new JournalEntryDraft("TRANSFER", "TRANSFER", "ref-1", currency, description, lines);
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
