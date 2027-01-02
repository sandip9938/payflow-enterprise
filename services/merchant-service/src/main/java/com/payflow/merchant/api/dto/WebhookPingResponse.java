package com.payflow.merchant.api.dto;

import java.time.Instant;
import java.util.UUID;

public record WebhookPingResponse(
        UUID eventId,
        UUID webhookEndpointId,
        String eventType,
        Instant queuedAt
) {
}
