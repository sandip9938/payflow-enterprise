package com.payflow.ledger.api;

import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.service.LedgerPostingResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Internal S2S response returned after atomically posting a balanced journal transaction.
 */
public record InternalLedgerPostingResponse(
        UUID journalId,
        String referenceCode,
        JournalTxType txType,
        String currency,
        Instant createdAt,
        List<Entry> entries
) {

    public record Entry(
            UUID id,
            UUID accountId,
            LedgerDirection direction,
            BigDecimal amount,
            BigDecimal balanceAfter,
            Instant createdAt
    ) {
    }

    public static InternalLedgerPostingResponse from(LedgerPostingResult result) {
        List<Entry> entryDtos = result.entries().stream()
                .map(entry -> new Entry(
                        entry.getId(),
                        entry.getAccountId(),
                        entry.getDirection(),
                        entry.getAmount(),
                        entry.getBalanceAfter(),
                        entry.getCreatedAt()
                ))
                .toList();
        return new InternalLedgerPostingResponse(
                result.journal().getId(),
                result.journal().getReferenceCode(),
                result.journal().getTxType(),
                result.journal().getCurrency(),
                result.journal().getCreatedAt(),
                entryDtos
        );
    }
}
