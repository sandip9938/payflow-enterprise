package com.payflow.ledger.api;

import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Immutable ledger statement row joining append-only {@code ledger_entries} with its parent
 * {@code journal_transactions} metadata in a single query (zero N+1 fetches).
 */
public record LedgerStatementEntryResponse(
        UUID id,
        UUID journalId,
        String referenceCode,
        JournalTxType txType,
        String currency,
        LedgerDirection direction,
        BigDecimal amount,
        BigDecimal balanceAfter,
        String description,
        Instant createdAt
) {
}
