package com.payflow.ledger.service;

import com.payflow.ledger.domain.JournalTxType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Immutable command submitted to {@link LedgerService#post(LedgerPostingCommand)} to record
 * a balanced double-entry journal transaction atomically.
 */
public record LedgerPostingCommand(
        String referenceCode,
        JournalTxType txType,
        String currency,
        String description,
        UUID originalJournalId,
        UUID createdBy,
        List<LedgerPostingLeg> legs
) {

    public LedgerPostingCommand {
        legs = legs == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(legs));
    }
}
