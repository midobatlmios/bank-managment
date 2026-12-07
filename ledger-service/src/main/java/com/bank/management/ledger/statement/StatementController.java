package com.bank.management.ledger.statement;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.bank.management.ledger.security.CurrentUserProvider;
import com.bank.management.common.web.page.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Owner or staff; the service checks which (others get 404). */
@RestController
@Tag(name = "Statements")
@RequestMapping("/api/accounts/{accountId}/statement")
public class StatementController {
    private static final MediaType TEXT_CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final StatementService statementService;
    private final CurrentUserProvider currentUserProvider;

    public StatementController(StatementService statementService, CurrentUserProvider currentUserProvider) {
        this.statementService = statementService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('CUSTOMER', 'EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Account statement, newest first (owner or staff)")
    public PageResponse<StatementLine> statement(
            @PathVariable long accountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return statementService.page(accountId, currentUserProvider.getCurrentUser(), from, to, page, size);
    }

    /**
     * {@code attachment} makes the browser download the file instead of showing it.
     * The file name has dates only: no account number in it, since file names end up in
     * download folders and email attachments.
     */
    @GetMapping("/export")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Account statement as CSV, oldest first (owner or staff)")
    public ResponseEntity<String> export(
            @PathVariable long accountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        String csv = StatementCsv.write(
                statementService.export(accountId, currentUserProvider.getCurrentUser(), from, to),
                statementService.businessZone());
        return ResponseEntity.ok()
                .contentType(TEXT_CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("statement-" + from + "-to-" + to + ".csv")
                        .build()
                        .toString())
                .body(csv);
    }
}
