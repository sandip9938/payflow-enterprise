package com.payflow.merchant.api.dto;

import com.payflow.merchant.domain.WebhookEndpointStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Response returned once upon webhook registration; {@code signingSecret} is redacted in
 * {@link #toString()} and omitted from list responses.
 */
public record WebhookCreatedResponse(
        UUID id,
        String url,
        String signingSecret,
        List<String> events,
        WebhookEndpointStatus status,
        Instant createdAt
) {

    @Override
    public String toString() {
        return "WebhookCreatedResponse[id=" + id + ", status=" + status + "]";
    }
}
