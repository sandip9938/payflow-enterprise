package com.payflow.merchant.api.dto;

import com.payflow.merchant.domain.MerchantApiKey;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public record IssueApiKeyRequest(
        @NotBlank(message = "label is required")
        @Size(max = MerchantApiKey.MAX_LABEL_LENGTH, message = "label must not exceed 120 characters")
        String label,

        @Future(message = "expiresAt must be in the future")
        Instant expiresAt
) {
}
