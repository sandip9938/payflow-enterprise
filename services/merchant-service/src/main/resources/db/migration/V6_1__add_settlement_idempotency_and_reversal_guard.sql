-- Adds idempotency tracking and in-flight rejection reversal guard to settlement_payouts (Issue #22 fixes)
ALTER TABLE settlement_payouts
    ADD COLUMN reference_code VARCHAR(64) NULL,
    ADD COLUMN request_hash VARCHAR(64) NULL,
    ADD COLUMN reversal_pending BOOLEAN NOT NULL DEFAULT FALSE;

CREATE UNIQUE INDEX uk_settlement_payouts_reference_code
    ON settlement_payouts (reference_code)
    WHERE reference_code IS NOT NULL;
