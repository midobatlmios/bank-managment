package com.bank.management.ledger.journal;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JournalEntryRepository extends JpaRepository<JournalEntry, Long> {
    /** The REVERSAL entry that reversed this one, if any (the column is unique: at most one). */
    Optional<JournalEntry> findByReversesEntryId(long reversesEntryId);
}
