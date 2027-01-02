package com.payflow.outbox.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Per-endpoint webhook delivery attempt audit record mapped to {@code webhook_deliveries}.
 */
@Entity
@Table(name = "webhook_deliveries")
public class WebhookDelivery {

    public static final int MAX_SNIPPET_LENGTH = 512;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "outbox_event_id", nullable = false, updatable = false)
    private UUID outboxEventId;

    @Column(name = "webhook_endpoint_id", nullable = false, updatable = false)
    private UUID webhookEndpointId;

    @Column(name = "attempt_number", nullable = false, updatable = false)
    private int attemptNumber;

    @Column(name = "http_status", updatable = false)
    private Integer httpStatus;

    @Column(name = "response_snippet", length = MAX_SNIPPET_LENGTH, updatable = false)
    private String responseSnippet;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16, updatable = false)
    private WebhookDeliveryStatus status;

    @Column(name = "delivered_at", nullable = false, updatable = false)
    private Instant deliveredAt;

    protected WebhookDelivery() {
        // Required by JPA
    }

    public WebhookDelivery(
            UUID outboxEventId,
            UUID webhookEndpointId,
            int attemptNumber,
            Integer httpStatus,
            String responseSnippet,
            WebhookDeliveryStatus status,
            Instant deliveredAt
    ) {
        this.outboxEventId = Objects.requireNonNull(outboxEventId, "outboxEventId must not be null");
        this.webhookEndpointId = Objects.requireNonNull(webhookEndpointId, "webhookEndpointId must not be null");
        if (attemptNumber <= 0) {
            throw new IllegalArgumentException("attemptNumber must be positive");
        }
        this.attemptNumber = attemptNumber;
        this.httpStatus = httpStatus;
        this.responseSnippet = truncate(responseSnippet, MAX_SNIPPET_LENGTH);
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.deliveredAt = Objects.requireNonNull(deliveredAt, "deliveredAt must not be null");
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOutboxEventId() {
        return outboxEventId;
    }

    public UUID getWebhookEndpointId() {
        return webhookEndpointId;
    }

    public int getAttemptNumber() {
        return attemptNumber;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public String getResponseSnippet() {
        return responseSnippet;
    }

    public WebhookDeliveryStatus getStatus() {
        return status;
    }

    public Instant getDeliveredAt() {
        return deliveredAt;
    }
}
