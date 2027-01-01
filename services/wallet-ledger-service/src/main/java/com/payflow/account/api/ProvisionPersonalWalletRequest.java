package com.payflow.account.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

/**
 * Internal request payload to idempotently provision a user's personal wallet.
 */
public record ProvisionPersonalWalletRequest(
        @NotNull(message = "ownerUserId is required")
        UUID ownerUserId,
        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO code")
        String currency
) {
}
