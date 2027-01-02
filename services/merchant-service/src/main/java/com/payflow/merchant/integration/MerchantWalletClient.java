package com.payflow.merchant.integration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface MerchantWalletClient {

    UUID provisionMerchantWallet(UUID merchantId, UUID ownerUserId, String currency);

    AccountSnapshot getAccount(UUID accountId);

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
            Instant createdAt
    ) {
    }
}
