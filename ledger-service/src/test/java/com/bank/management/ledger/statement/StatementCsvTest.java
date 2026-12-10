package com.bank.management.ledger.statement;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.bank.management.ledger.journal.PostingDirection;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class StatementCsvTest {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");

    @Test
    void writesAHeaderThenOneCrlfLinePerPostingInLocalBankTime() {
        String csv = StatementCsv.write(List.of(
                line("DEPOSIT", PostingDirection.CREDIT, "1000.00", "1000.00", null, "ref-1"),
                line("TRANSFER", PostingDirection.DEBIT, "200.50", "799.50", "Rent", "ref-2")),
                CASABLANCA);

        assertEquals(
                StatementCsv.HEADER + "\r\n"
                        + "2026-06-15T15:03:12+01:00,DEPOSIT,CREDIT,1000.00,1000.00,MAD,,ref-1\r\n"
                        + "2026-06-15T15:03:12+01:00,TRANSFER,DEBIT,200.50,799.50,MAD,Rent,ref-2\r\n",
                csv);
    }

    @Test
    void emptyStatementIsJustTheHeader() {
        assertEquals(StatementCsv.HEADER + "\r\n", StatementCsv.write(List.of(), CASABLANCA));
    }

    @Test
    void amountsAreWrittenWithoutScientificNotation() {
        String csv = StatementCsv.write(
                List.of(line("DEPOSIT", PostingDirection.CREDIT, "10000000.00", "10000000.00", null, "r")),
                CASABLANCA);
        assertEquals(true, csv.contains(",10000000.00,10000000.00,"), csv);
    }

    @Test
    void cellsWithCommasQuotesOrLineBreaksAreQuotedAndQuotesDoubled() {
        assertEquals("plain", StatementCsv.cell("plain"));
        assertEquals("\"Rent, November\"", StatementCsv.cell("Rent, November"));
        assertEquals("\"The \"\"big\"\" one\"", StatementCsv.cell("The \"big\" one"));
        assertEquals("\"line1\nline2\"", StatementCsv.cell("line1\nline2"));
        assertEquals("", StatementCsv.cell(null));
    }

    @Test
    void cellsThatLookLikeFormulasAreMadeHarmless() {
        assertEquals("'=1+1", StatementCsv.cell("=1+1"));
        assertEquals("'+33 6 12", StatementCsv.cell("+33 6 12"));
        assertEquals("'-5", StatementCsv.cell("-5"));
        assertEquals("'@SUM(A1)", StatementCsv.cell("@SUM(A1)"));
        // Both rules at once: neutralised AND quoted (it contains commas and quotes).
        assertEquals(
                "\"'=HYPERLINK(\"\"http://evil\"\",\"\"Click\"\")\"",
                StatementCsv.cell("=HYPERLINK(\"http://evil\",\"Click\")"));
        // Only the first character matters: a dash in the middle is normal text.
        assertEquals("Rent - November", StatementCsv.cell("Rent - November"));
    }

    private static StatementLine line(
            String type,
            PostingDirection direction,
            String amount,
            String balanceAfter,
            String description,
            String reference) {
        return new StatementLine(
                1L,
                // June: UTC+1 in every version of the time-zone data (UTC+0 from 2026-09-20).
                Instant.parse("2026-06-15T14:03:12.123456Z"),
                type,
                direction,
                new BigDecimal(amount),
                new BigDecimal(balanceAfter),
                "MAD",
                description,
                reference);
    }
}
