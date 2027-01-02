package com.payflow.merchant.api.dto;

import com.payflow.merchant.domain.SettlementPayout;
import com.payflow.merchant.domain.SettlementStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record SettlementResponse(
        UUID id,
        UUID merchantId,
        UUID sourceAccountId,
        UUID journalId,
        BigDecimal amount,
        String currency,
        String bankReference,
        SettlementStatus status,
        UUID reviewedBy,
        Instant createdAt,
        Instant updatedAt
) {

    public static SettlementResponse from(SettlementPayout payout) {
        return new SettlementResponse(
                payout.getId(),
                payout.getMerchantId(),
                payout.getSourceAccountId(),
                payout.getPaymentId(),
                payout.getAmount(),
                payout.getCurrency(),
                payout.getBankReference(),
                payout.getStatus(),
                payout.getReviewedBy(),
                payout.getCreatedAt(),
                payout.getUpdatedAt()
        );
    }
}
