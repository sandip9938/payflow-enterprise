-- PayFlow Enterprise Risk Alerts & Immutable Audit Logs schema (Issue #24)
-- Supports KYC rolling daily velocity limits, burst transfer alerts, and compliance auditing
-- inside the isolated payflow_payment database (no cross-database foreign keys).

CREATE TABLE risk_alerts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id UUID NULL,
    user_id UUID NOT NULL,
    rule_code VARCHAR(64) NOT NULL,
    severity VARCHAR(16) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'OPEN',
    details JSONB NULL,
    reviewed_by UUID NULL,
    reviewed_at TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_risk_alerts_payment
        FOREIGN KEY (payment_id) REFERENCES payments (id) ON DELETE RESTRICT,
    CONSTRAINT chk_risk_alerts_rule_code_not_blank CHECK (btrim(rule_code) <> ''),
    CONSTRAINT chk_risk_alerts_severity CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH')),
    CONSTRAINT chk_risk_alerts_status CHECK (status IN ('OPEN', 'RESOLVED_SAFE', 'CONFIRMED_FRAUD')),
    CONSTRAINT chk_risk_alerts_reviewed CHECK (
        (status = 'OPEN' AND reviewed_by IS NULL AND reviewed_at IS NULL)
        OR (status <> 'OPEN' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL)
    )
);

CREATE INDEX idx_risk_alerts_status_created_at
    ON risk_alerts (status, created_at DESC);

CREATE INDEX idx_risk_alerts_user_created_at
    ON risk_alerts (user_id, created_at DESC);

CREATE INDEX idx_risk_alerts_payment_id
    ON risk_alerts (payment_id)
    WHERE payment_id IS NOT NULL;

CREATE TABLE audit_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_user_id UUID NULL,
    actor_role VARCHAR(64) NULL,
    action VARCHAR(100) NOT NULL,
    entity_type VARCHAR(64) NOT NULL,
    entity_id UUID NULL,
    correlation_id VARCHAR(128) NULL,
    ip_address VARCHAR(64) NULL,
    metadata JSONB NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_audit_logs_action_not_blank CHECK (btrim(action) <> ''),
    CONSTRAINT chk_audit_logs_entity_type_not_blank CHECK (btrim(entity_type) <> '')
);

CREATE INDEX idx_audit_logs_entity_created_at
    ON audit_logs (entity_type, entity_id, created_at DESC);
