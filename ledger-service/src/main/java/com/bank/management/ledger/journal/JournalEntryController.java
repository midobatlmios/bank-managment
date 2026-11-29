package com.bank.management.ledger.journal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Journal")
@RequestMapping("/api/journal-entries")
public class JournalEntryController {
    private final ReversalService reversalService;

    public JournalEntryController(ReversalService reversalService) {
        this.reversalService = reversalService;
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('EMPLOYEE', 'ADMIN')")
    @Operation(summary = "Get a journal entry with its postings (staff)")
    public JournalEntryResponse findById(@PathVariable long id) {
        return reversalService.findById(id);
    }

    /** 201 with the new REVERSAL entry. See DESIGN §5.1 for why there is no Idempotency-Key. */
    @PostMapping("/{id}/reverse")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Reverse a journal entry with a mirror entry (admin)")
    public JournalEntryResponse reverse(@PathVariable long id, @Valid @RequestBody ReverseEntryRequest request) {
        return reversalService.reverse(id, request.reason());
    }
}
