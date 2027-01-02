package com.payflow.payment.integration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Port for querying accounts and posting balanced double-entry journals on
 * {@code wallet-ledger-service}.
 */
public interface WalletLedgerClient {

    AccountSnapshot getAccount(UUID accountId);

    List<AccountSnapshot> getAccountsByOwner(UUID ownerUserId);

    AccountSnapshot getSystemAccount(String accountType, String currency);

    JournalPostingResponse postJournal(JournalPostingPayload payload);

    record AccountSnapshot(
            UUID id,
            String accountNumber,
            UUID ownerUserId,
            UUID merchantId,
            String accountType,
            String currency,
            BigDecimal balance,
            String status,
            Long version,
            Instant createdAt
    ) {
    }

    record JournalPostingPayload(
            String referenceCode,
            String txType,
            String currency,
            String description,
            UUID originalJournalId,
            UUID createdBy,
            List<Leg> legs
    ) {
        public record Leg(UUID accountId, String direction, BigDecimal amount) {
        }
    }

    record JournalPostingResponse(
            UUID journalId,
            String referenceCode,
            String txType,
            String currency,
            Instant createdAt,
            List<Entry> entries
    ) {
        public record Entry(
                UUID id,
                UUID accountId,
                String direction,
                BigDecimal amount,
                BigDecimal balanceAfter,
                Instant createdAt
        ) {
        }
    }
}
