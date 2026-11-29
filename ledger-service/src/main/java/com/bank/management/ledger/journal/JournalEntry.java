package com.bank.management.ledger.journal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "journal_entries")
public class JournalEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 36)
    private String reference;

    @Column(nullable = false, length = 20)
    private String type;

    @Column(nullable = false, length = 20)
    private String source;

    @Column(name = "source_ref", nullable = false, length = 100)
    private String sourceRef;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(length = 255)
    private String description;

    @Column(name = "reverses_entry_id", unique = true)
    private Long reversesEntryId;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected JournalEntry() {
    }

    public JournalEntry(JournalEntryDraft draft, Long createdBy, Instant createdAt) {
        this(draft, null, createdBy, createdAt);
    }

    /** {@code reversesEntryId} is set only on a REVERSAL entry; the column is unique, so an entry is reversed at most once. */
    public JournalEntry(JournalEntryDraft draft, Long reversesEntryId, Long createdBy, Instant createdAt) {
        this.reversesEntryId = reversesEntryId;
        this.reference = UUID.randomUUID().toString();
        this.type = draft.type();
        this.source = draft.source();
        this.sourceRef = draft.sourceRef();
        this.currency = draft.currency();
        this.description = draft.description();
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getReference() {
        return reference;
    }

    public String getType() {
        return type;
    }

    public String getSource() {
        return source;
    }

    public String getSourceRef() {
        return sourceRef;
    }

    public String getCurrency() {
        return currency;
    }

    public String getDescription() {
        return description;
    }

    public Long getReversesEntryId() {
        return reversesEntryId;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
