-- PayFlow Enterprise Payment Service Transactional Outbox table (Issue #23)
-- Enqueued inside the same PostgreSQL transaction as payment, transfer, and refund commits
-- so a rolled-back transaction leaves zero orphaned outbox rows.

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
