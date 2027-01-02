-- PayFlow Enterprise Payments & Idempotency schema (Issue #14)
-- Owns payment lifecycle state tracking and API idempotency records inside
-- the isolated payflow_payment database (no cross-database foreign keys).

CREATE TABLE payments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    external_ref VARCHAR(64) NOT NULL,
    payment_type VARCHAR(32) NOT NULL,
    source_account_id UUID NOT NULL,
    destination_account_id UUID NOT NULL,
    merchant_id UUID NULL,
    journal_id UUID NULL,
    original_payment_id UUID NULL,
    amount NUMERIC(19, 4) NOT NULL,
    fee_amount NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'INITIATED',
    failure_reason VARCHAR(500) NULL,
    initiated_by UUID NULL,
    metadata JSONB NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_payments_external_ref UNIQUE (external_ref),
    CONSTRAINT uk_payments_journal_id UNIQUE (journal_id),
    CONSTRAINT chk_payments_external_ref_not_blank CHECK (btrim(external_ref) <> ''),
    CONSTRAINT chk_payments_payment_type CHECK (
        payment_type IN ('DEPOSIT', 'P2P_TRANSFER', 'MERCHANT_PAYMENT', 'REFUND', 'REVERSAL')
    ),
    CONSTRAINT chk_payments_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_payments_fee_non_negative CHECK (fee_amount >= 0),
    CONSTRAINT chk_payments_currency_iso CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_payments_status CHECK (
        status IN (
            'INITIATED',
            'PENDING',
            'PROCESSING',
            'SUCCEEDED',
            'FAILED',
            'PARTIALLY_REFUNDED',
            'REFUNDED',
            'REVERSED'
        )
    ),
    CONSTRAINT chk_payments_version_non_negative CHECK (version >= 0),
    CONSTRAINT chk_payments_not_self_ref CHECK (
        original_payment_id IS NULL OR original_payment_id <> id
    ),
    CONSTRAINT chk_payments_settled_has_journal CHECK (
        status NOT IN ('SUCCEEDED', 'PARTIALLY_REFUNDED', 'REFUNDED', 'REVERSED')
        OR journal_id IS NOT NULL
    ),
    CONSTRAINT fk_payments_original_payment
        FOREIGN KEY (original_payment_id) REFERENCES payments (id) ON DELETE RESTRICT
);

CREATE INDEX idx_payments_source_created_at
    ON payments (source_account_id, created_at DESC);

CREATE INDEX idx_payments_dest_created_at
    ON payments (destination_account_id, created_at DESC);

CREATE INDEX idx_payments_merchant_status
    ON payments (merchant_id, status)
    WHERE merchant_id IS NOT NULL;

CREATE INDEX idx_payments_original_payment_id
    ON payments (original_payment_id)
    WHERE original_payment_id IS NOT NULL;

CREATE INDEX idx_payments_initiated_by_created_at
    ON payments (initiated_by, created_at DESC)
    WHERE initiated_by IS NOT NULL;

CREATE TABLE idempotency_keys (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    endpoint VARCHAR(120) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'IN_PROGRESS',
    response_status INT NULL,
    response_body JSONB NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_idempotency_actor_key UNIQUE (actor_id, idempotency_key),
    CONSTRAINT chk_idempotency_key_not_blank CHECK (btrim(idempotency_key) <> ''),
    CONSTRAINT chk_idempotency_request_hash_hex CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_idempotency_endpoint_not_blank CHECK (btrim(endpoint) <> ''),
    CONSTRAINT chk_idempotency_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'FAILED')),
    CONSTRAINT chk_idempotency_response_status CHECK (
        response_status IS NULL OR (response_status >= 100 AND response_status <= 599)
    )
);

CREATE INDEX idx_idempotency_keys_expires_at
    ON idempotency_keys (expires_at);
