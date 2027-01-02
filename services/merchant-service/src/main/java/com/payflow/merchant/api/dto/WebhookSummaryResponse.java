package com.payflow.merchant.api.dto;

import com.payflow.merchant.domain.WebhookEndpointStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record WebhookSummaryResponse(
        UUID id,
        String url,
        List<String> events,
        WebhookEndpointStatus status,
        Instant createdAt
) {
}
