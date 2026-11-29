package com.bank.management.ledger.statement;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Writes statement lines as CSV (RFC 4180: comma-separated, CRLF line ends, quotes doubled).
 *
 * <p>Two rules worth knowing:
 * <ul>
 *   <li><b>Quoting.</b> A description may contain commas, quotes or line breaks. Such a cell
 *       is wrapped in quotes, and quotes inside it are doubled ({@code "} becomes {@code ""}),
 *       so the columns never shift.</li>
 *   <li><b>Formula injection.</b> A transfer description is written by the <em>sender</em>
 *       but appears in the <em>receiver's</em> CSV. Spreadsheet programs run a cell that starts
 *       with {@code = + - @} as a formula, so {@code =HYPERLINK("http://evil",...)} could be
 *       planted in someone else's file. Such cells get a leading {@code '}, which makes
 *       Excel and LibreOffice show the text as plain text.</li>
 * </ul>
 */
final class StatementCsv {
    static final String HEADER =
            "date,type,direction,amount,balance_after,currency,description,reference";
    private static final String LINE_END = "\r\n";

    private StatementCsv() {
    }

    static String write(List<StatementLine> lines, ZoneId zone) {
        // Local bank time with its offset, e.g. 2026-11-29T15:03:12+01:00: readable and exact.
        DateTimeFormatter dateFormat = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(zone);
        StringBuilder csv = new StringBuilder(HEADER).append(LINE_END);
        for (StatementLine line : lines) {
            csv.append(dateFormat.format(line.createdAt().truncatedTo(ChronoUnit.SECONDS)))
                    .append(',').append(cell(line.entryType()))
                    .append(',').append(line.direction())
                    .append(',').append(line.amount().toPlainString())
                    .append(',').append(line.balanceAfter() == null ? "" : line.balanceAfter().toPlainString())
                    .append(',').append(cell(line.currency()))
                    .append(',').append(cell(line.description()))
                    .append(',').append(cell(line.reference()))
                    .append(LINE_END);
        }
        return csv.toString();
    }

    static String cell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String safe = startsLikeAFormula(value) ? "'" + value : value;
        boolean needsQuotes = safe.indexOf(',') >= 0
                || safe.indexOf('"') >= 0
                || safe.indexOf('\n') >= 0
                || safe.indexOf('\r') >= 0;
        return needsQuotes ? '"' + safe.replace("\"", "\"\"") + '"' : safe;
    }

    private static boolean startsLikeAFormula(String value) {
        char first = value.charAt(0);
        return first == '=' || first == '+' || first == '-' || first == '@'
                || first == '\t' || first == '\r';
    }
}
