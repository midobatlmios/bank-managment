package com.bank.management.ledger.journal;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.audit.AuditService;
import com.bank.management.ledger.security.CurrentUserProvider;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reversing a journal entry (DESIGN §8.4 "Reversals").
 *
 * <p>In double-entry bookkeeping you never edit or delete an entry. A mistake is undone by a
 * new entry that mirrors it: every DEBIT becomes a CREDIT of the same amount on the same
 * account, and the other way round. History keeps both, and the books still balance.
 */
@Service
public class ReversalService {
    /** §8.4: these can be reversed. Not REVERSAL (no reversal of a reversal), INTEREST or the seed. */
    static final Set<String> REVERSIBLE_TYPES = Set.of("DEPOSIT", "WITHDRAWAL", "TRANSFER", "FEE");
    static final String REVERSAL = "REVERSAL";
    private static final int DESCRIPTION_MAX = 255;

    private final JournalEntryRepository entryRepository;
    private final PostingRepository postingRepository;
    private final PostingService postingService;
    private final AuditService auditService;
    private final CurrentUserProvider currentUserProvider;

    public ReversalService(
            JournalEntryRepository entryRepository,
            PostingRepository postingRepository,
            PostingService postingService,
            AuditService auditService,
            CurrentUserProvider currentUserProvider) {
        this.entryRepository = entryRepository;
        this.postingRepository = postingRepository;
        this.postingService = postingService;
        this.auditService = auditService;
        this.currentUserProvider = currentUserProvider;
    }

    @Transactional(readOnly = true)
    public JournalEntryResponse findById(long entryId) {
        JournalEntry entry = entryRepository.findById(entryId)
                .orElseThrow(() -> new NotFoundException("Journal entry not found"));
        return response(entry);
    }

    /**
     * READ COMMITTED, set here because the transaction starts here (§5.2). The reads before
     * PostingService's lock are safe: a journal entry and its postings never change once
     * written, and under READ COMMITTED the locked account rows are always read fresh.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JournalEntryResponse reverse(long entryId, String reason) {
        long adminId = currentUserProvider.getCurrentUser().userId();
        JournalEntry original = entryRepository.findById(entryId)
                .orElseThrow(() -> new NotFoundException("Journal entry not found"));

        if (REVERSAL.equals(original.getType())) {
            throw new BusinessException(ErrorCode.INVALID_STATE, "A reversal can't itself be reversed");
        }
        if (!REVERSIBLE_TYPES.contains(original.getType())) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE,
                    "Entries of type " + original.getType() + " can't be reversed");
        }
        if (entryRepository.findByReversesEntryId(entryId).isPresent()) {
            throw alreadyReversed();
        }

        // The mirror: same accounts, same amounts, opposite directions. Both sides of a
        // transfer are reversed together, so the entry stays balanced (§8.4: "the whole entry").
        List<PostingLine> mirror = postingRepository.findAllByEntry_Id(entryId).stream()
                .map(posting -> new PostingLine(
                        posting.getAccount().getId(),
                        posting.getDirection() == PostingDirection.DEBIT
                                ? PostingDirection.CREDIT
                                : PostingDirection.DEBIT,
                        posting.getAmount()))
                .toList();

        JournalEntry reversal;
        try {
            reversal = postingService.postCorrection(
                    new JournalEntryDraft(
                            REVERSAL,
                            REVERSAL,
                            original.getReference(),
                            original.getCurrency(),
                            description(reason),
                            mirror),
                    entryId,
                    adminId);
        } catch (BusinessException exception) {
            // Another admin reversed it a moment ago: one of the unique keys stopped the second one.
            if (exception.getErrorCode() == ErrorCode.DUPLICATE) {
                throw alreadyReversed();
            }
            throw exception;
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reversalEntryId", reversal.getId());
        details.put("originalType", original.getType());
        details.put("reason", reason);
        auditService.record("JOURNAL_ENTRY_REVERSED", "JOURNAL_ENTRY", Long.toString(entryId), details);

        return response(reversal);
    }

    private JournalEntryResponse response(JournalEntry entry) {
        return JournalEntryResponse.from(
                entry,
                postingRepository.findAllByEntry_Id(entry.getId()),
                entryRepository.findByReversesEntryId(entry.getId()).map(JournalEntry::getId).orElse(null));
    }

    /** The column holds 255 characters; the full reason (up to 500) is kept in the audit log. */
    private static String description(String reason) {
        String text = "Reversal: " + reason.strip();
        return text.length() <= DESCRIPTION_MAX ? text : text.substring(0, DESCRIPTION_MAX - 3) + "...";
    }

    private static BusinessException alreadyReversed() {
        return new BusinessException(ErrorCode.ALREADY_REVERSED, "This entry has already been reversed");
    }
}
