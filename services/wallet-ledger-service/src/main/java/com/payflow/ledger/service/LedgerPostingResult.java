package com.payflow.ledger.service;

import com.payflow.ledger.domain.JournalTransaction;
import com.payflow.ledger.domain.LedgerEntry;
import java.util.List;
import java.util.Objects;

/**
 * Result returned after atomically posting a balanced journal transaction and its append-only entries.
 */
public record LedgerPostingResult(
        JournalTransaction journal,
        List<LedgerEntry> entries
) {

    public LedgerPostingResult {
        Objects.requireNonNull(journal, "journal must not be null");
        Objects.requireNonNull(entries, "entries must not be null");
        entries = List.copyOf(entries);
    }
}
