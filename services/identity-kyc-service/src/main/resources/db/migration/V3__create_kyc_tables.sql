-- PayFlow Enterprise KYC compliance schema (Issue #8)
-- Creates kyc_profiles storing only document_type and document_last4 (never full raw ID numbers).

CREATE TABLE kyc_profiles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    tier VARCHAR(16) NOT NULL DEFAULT 'TIER_0',
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    document_type VARCHAR(32) NOT NULL,
    document_last4 VARCHAR(4) NOT NULL,
    verified_by UUID NULL,
    verified_at TIMESTAMPTZ NULL,
    rejection_reason VARCHAR(500) NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_kyc_profiles_user_id UNIQUE (user_id),
    CONSTRAINT fk_kyc_profiles_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_kyc_profiles_verified_by FOREIGN KEY (verified_by) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_kyc_profiles_tier CHECK (tier IN ('TIER_0', 'TIER_1', 'TIER_2')),
    CONSTRAINT chk_kyc_profiles_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT chk_kyc_profiles_document_type CHECK (document_type IN ('PASSPORT', 'NATIONAL_ID', 'DRIVERS_LICENSE', 'TAX_ID')),
    CONSTRAINT chk_kyc_profiles_document_last4_format CHECK (document_last4 ~ '^[A-Za-z0-9]{4}$'),
    CONSTRAINT chk_kyc_profiles_rejection_reason CHECK (
        (status = 'REJECTED' AND rejection_reason IS NOT NULL AND btrim(rejection_reason) <> '')
        OR (status <> 'REJECTED' AND rejection_reason IS NULL)
    ),
    CONSTRAINT chk_kyc_profiles_verified_metadata CHECK (
        (status = 'PENDING' AND verified_at IS NULL AND verified_by IS NULL)
        OR (status IN ('APPROVED', 'REJECTED') AND verified_at IS NOT NULL)
    )
);

CREATE INDEX idx_kyc_profiles_status_created_at ON kyc_profiles (status, created_at DESC);
CREATE INDEX idx_kyc_profiles_verified_by ON kyc_profiles (verified_by) WHERE verified_by IS NOT NULL;
