-- PayFlow Enterprise Transactional Outbox & Webhook Deliveries schema (Issue #23)
-- Guarantees at-least-once signed webhook delivery without external message brokers.

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(80) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_error VARCHAR(1000) NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    published_at TIMESTAMPTZ NULL,
    CONSTRAINT chk_outbox_events_aggregate_type_not_blank CHECK (btrim(aggregate_type) <> ''),
    CONSTRAINT chk_outbox_events_event_type_not_blank CHECK (btrim(event_type) <> ''),
    CONSTRAINT chk_outbox_events_status CHECK (
        status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'FAILED_PERMANENT')
    ),
    CONSTRAINT chk_outbox_events_attempts_non_negative CHECK (attempts >= 0)
);

CREATE INDEX idx_outbox_events_pending_next_attempt
    ON outbox_events (next_attempt_at)
    WHERE status IN ('PENDING', 'PROCESSING');

CREATE TABLE webhook_deliveries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    outbox_event_id UUID NOT NULL,
    webhook_endpoint_id UUID NOT NULL,
    attempt_number INT NOT NULL,
    http_status INT NULL,
    response_snippet VARCHAR(512) NULL,
    status VARCHAR(16) NOT NULL,
    delivered_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_webhook_deliveries_outbox_event
        FOREIGN KEY (outbox_event_id) REFERENCES outbox_events (id) ON DELETE RESTRICT,
    CONSTRAINT fk_webhook_deliveries_endpoint
        FOREIGN KEY (webhook_endpoint_id) REFERENCES webhook_endpoints (id) ON DELETE RESTRICT,
    CONSTRAINT chk_webhook_deliveries_attempt_positive CHECK (attempt_number > 0),
    CONSTRAINT chk_webhook_deliveries_status CHECK (status IN ('DELIVERED', 'FAILED'))
);

CREATE INDEX idx_webhook_deliveries_outbox_event
    ON webhook_deliveries (outbox_event_id, attempt_number);
