package com.payflow.merchant.api.dto;

import com.payflow.merchant.domain.ApiKeyStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * Response returned ONCE upon API key creation. The plaintext {@code apiKey} is never persisted
 * or retrievable again after this response.
 */
public record ApiKeyIssuedResponse(
        UUID id,
        String keyPrefix,
        String apiKey,
        String label,
        ApiKeyStatus status,
        Instant expiresAt,
        Instant createdAt
) {

    @Override
    public String toString() {
        return "ApiKeyIssuedResponse[id=" + id + ", keyPrefix=" + keyPrefix + ", status=" + status + "]";
    }
}
