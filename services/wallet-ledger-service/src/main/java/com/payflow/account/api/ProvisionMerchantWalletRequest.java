package com.payflow.account.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

/**
 * Internal request payload to idempotently provision a merchant wallet.
 */
public record ProvisionMerchantWalletRequest(
        @NotNull(message = "merchantId is required")
        UUID merchantId,
        @NotNull(message = "ownerUserId is required")
        UUID ownerUserId,
        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO code")
        String currency
) {
}
