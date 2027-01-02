-- PayFlow Enterprise Merchant, API Keys, Webhooks & Settlements schema (Issue #19)
-- Isolated payflow_merchant database (no cross-database foreign keys).

CREATE TABLE merchants (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id UUID NOT NULL,
    business_name VARCHAR(150) NOT NULL,
    business_category VARCHAR(80) NOT NULL,
    fee_bps INT NOT NULL DEFAULT 150,
    default_currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    wallet_account_id UUID NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_merchants_owner_user_id UNIQUE (owner_user_id),
    CONSTRAINT chk_merchants_business_name_not_blank CHECK (btrim(business_name) <> ''),
    CONSTRAINT chk_merchants_business_category_not_blank CHECK (btrim(business_category) <> ''),
    CONSTRAINT chk_merchants_fee_bps_range CHECK (fee_bps >= 0 AND fee_bps <= 10000),
    CONSTRAINT chk_merchants_currency_iso CHECK (default_currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_merchants_status CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED')),
    CONSTRAINT chk_merchants_version_non_negative CHECK (version >= 0)
);

CREATE TABLE merchant_api_keys (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    merchant_id UUID NOT NULL,
    key_prefix VARCHAR(24) NOT NULL,
    key_hash VARCHAR(64) NOT NULL,
    label VARCHAR(120) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    last_used_at TIMESTAMPTZ NULL,
    expires_at TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_merchant_api_keys_key_hash UNIQUE (key_hash),
    CONSTRAINT fk_merchant_api_keys_merchant
        FOREIGN KEY (merchant_id) REFERENCES merchants (id) ON DELETE RESTRICT,
    CONSTRAINT chk_merchant_api_keys_prefix_not_blank CHECK (btrim(key_prefix) <> ''),
    CONSTRAINT chk_merchant_api_keys_hash_hex CHECK (key_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_merchant_api_keys_label_not_blank CHECK (btrim(label) <> ''),
    CONSTRAINT chk_merchant_api_keys_status CHECK (status IN ('ACTIVE', 'REVOKED'))
);

CREATE INDEX idx_merchant_api_keys_merchant_status
    ON merchant_api_keys (merchant_id, status);

CREATE TABLE webhook_endpoints (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    merchant_id UUID NOT NULL,
    url VARCHAR(512) NOT NULL,
    signing_secret VARCHAR(128) NOT NULL,
    subscribed_events JSONB NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_webhook_endpoints_merchant
        FOREIGN KEY (merchant_id) REFERENCES merchants (id) ON DELETE RESTRICT,
    CONSTRAINT chk_webhook_endpoints_url_not_blank CHECK (btrim(url) <> ''),
    CONSTRAINT chk_webhook_endpoints_secret_not_blank CHECK (btrim(signing_secret) <> ''),
    CONSTRAINT chk_webhook_endpoints_status CHECK (status IN ('ACTIVE', 'DISABLED'))
);

CREATE INDEX idx_webhook_endpoints_merchant_status
    ON webhook_endpoints (merchant_id, status);

CREATE TABLE settlement_payouts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    merchant_id UUID NOT NULL,
    source_account_id UUID NOT NULL,
    payment_id UUID NULL,
    amount NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    bank_reference VARCHAR(128) NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'REQUESTED',
    reviewed_by UUID NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_settlement_payouts_merchant
        FOREIGN KEY (merchant_id) REFERENCES merchants (id) ON DELETE RESTRICT,
    CONSTRAINT chk_settlement_payouts_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_settlement_payouts_currency_iso CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_settlement_payouts_status CHECK (status IN ('REQUESTED', 'APPROVED', 'PAID', 'REJECTED')),
    CONSTRAINT chk_settlement_payouts_version_non_negative CHECK (version >= 0)
);

CREATE INDEX idx_settlement_payouts_merchant_status
    ON settlement_payouts (merchant_id, status);
