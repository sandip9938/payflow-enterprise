package com.payflow.merchant.api.dto;

import java.util.UUID;

public record MerchantApiContextResponse(
        UUID merchantId,
        UUID apiKeyId,
        UUID ownerUserId,
        String keyPrefix
) {
}
