package com.payflow.merchant.api.dto;

import java.time.Instant;
import java.util.UUID;

public record WebhookDeliveryResponse(
        UUID id,
        UUID outboxEventId,
        UUID webhookEndpointId,
        String endpointUrl,
        String eventType,
        int attemptNumber,
        Integer httpStatus,
        String responseSnippet,
        String deliveryStatus,
        String outboxStatus,
        Instant nextAttemptAt,
        String maskedSignature,
        Instant deliveredAt
) {
}
