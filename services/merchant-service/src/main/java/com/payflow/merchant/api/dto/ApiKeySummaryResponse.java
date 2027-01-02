package com.payflow.merchant.api.dto;

import com.payflow.merchant.domain.ApiKeyStatus;
import com.payflow.merchant.domain.MerchantApiKey;
import java.time.Instant;
import java.util.UUID;

public record ApiKeySummaryResponse(
        UUID id,
        String keyPrefix,
        String label,
        ApiKeyStatus status,
        Instant lastUsedAt,
        Instant expiresAt,
        Instant createdAt
) {

    public static ApiKeySummaryResponse from(MerchantApiKey key) {
        return new ApiKeySummaryResponse(
                key.getId(),
                key.getKeyPrefix(),
                key.getLabel(),
                key.getStatus(),
                key.getLastUsedAt(),
                key.getExpiresAt(),
                key.getCreatedAt()
        );
    }
}
