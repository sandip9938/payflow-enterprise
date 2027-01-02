package com.payflow.merchant.security;

import java.util.Objects;
import java.util.UUID;

/**
 * Authenticated principal representing a merchant calling S2S endpoints with {@code X-API-Key}.
 */
public record MerchantApiKeyPrincipal(
        UUID merchantId,
        UUID apiKeyId,
        UUID ownerUserId,
        String keyPrefix
) {

    public MerchantApiKeyPrincipal {
        Objects.requireNonNull(merchantId, "merchantId must not be null");
        Objects.requireNonNull(apiKeyId, "apiKeyId must not be null");
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        if (keyPrefix == null || keyPrefix.isBlank()) {
            throw new IllegalArgumentException("keyPrefix must not be blank");
        }
    }
}
