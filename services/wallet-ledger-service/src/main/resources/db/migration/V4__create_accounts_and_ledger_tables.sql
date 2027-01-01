-- PayFlow Enterprise Accounts & Double-Entry Ledger schema (Issue #10)
-- Owns wallet accounts, immutable journal headers, and append-only ledger entries
-- inside the isolated payflow_ledger database (no cross-database foreign keys).

CREATE TABLE accounts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    account_number VARCHAR(32) NOT NULL,
    owner_user_id UUID NULL,
    merchant_id UUID NULL,
    account_type VARCHAR(32) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    balance NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_accounts_account_number UNIQUE (account_number),
    CONSTRAINT chk_accounts_account_number_not_blank CHECK (btrim(account_number) <> ''),
    CONSTRAINT chk_accounts_account_type CHECK (
        account_type IN ('PERSONAL', 'MERCHANT', 'SYSTEM_CLEARING', 'SYSTEM_FEE_REVENUE', 'SYSTEM_SETTLEMENT')
    ),
    CONSTRAINT chk_accounts_currency_iso CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_accounts_status CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED')),
    CONSTRAINT chk_accounts_version_non_negative CHECK (version >= 0),
    CONSTRAINT chk_accounts_owner_shape CHECK (
        (account_type = 'PERSONAL' AND owner_user_id IS NOT NULL AND merchant_id IS NULL)
        OR (account_type = 'MERCHANT' AND merchant_id IS NOT NULL)
        OR (account_type LIKE 'SYSTEM_%' AND owner_user_id IS NULL AND merchant_id IS NULL)
    ),
    CONSTRAINT chk_accounts_non_negative_balance CHECK (
        account_type LIKE 'SYSTEM_%' OR balance >= 0
    )
);

CREATE UNIQUE INDEX ux_accounts_personal_owner_currency
    ON accounts (owner_user_id, currency)
    WHERE account_type = 'PERSONAL';

CREATE UNIQUE INDEX ux_accounts_merchant_currency
    ON accounts (merchant_id, currency)
    WHERE account_type = 'MERCHANT';

CREATE UNIQUE INDEX ux_accounts_system_type_currency
    ON accounts (account_type, currency)
    WHERE account_type LIKE 'SYSTEM_%';

CREATE INDEX idx_accounts_owner_user_id
    ON accounts (owner_user_id)
    WHERE owner_user_id IS NOT NULL;

CREATE INDEX idx_accounts_merchant_id
    ON accounts (merchant_id)
    WHERE merchant_id IS NOT NULL;

CREATE TABLE journal_transactions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reference_code VARCHAR(64) NOT NULL,
    tx_type VARCHAR(32) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    description VARCHAR(500) NULL,
    original_journal_id UUID NULL,
    created_by UUID NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_journal_transactions_reference_code UNIQUE (reference_code),
    CONSTRAINT chk_journal_transactions_reference_not_blank CHECK (btrim(reference_code) <> ''),
    CONSTRAINT chk_journal_transactions_tx_type CHECK (
        tx_type IN ('DEPOSIT', 'P2P_TRANSFER', 'MERCHANT_PAYMENT', 'REFUND', 'REVERSAL', 'SETTLEMENT')
    ),
    CONSTRAINT chk_journal_transactions_currency_iso CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_journal_transactions_not_self_ref CHECK (
        original_journal_id IS NULL OR original_journal_id <> id
    ),
    CONSTRAINT fk_journal_transactions_original
        FOREIGN KEY (original_journal_id) REFERENCES journal_transactions (id) ON DELETE RESTRICT
);

CREATE INDEX idx_journal_transactions_created_at
    ON journal_transactions (created_at DESC);

CREATE INDEX idx_journal_transactions_original_journal_id
    ON journal_transactions (original_journal_id)
    WHERE original_journal_id IS NOT NULL;

CREATE TABLE ledger_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    journal_id UUID NOT NULL,
    account_id UUID NOT NULL,
    direction VARCHAR(16) NOT NULL,
    amount NUMERIC(19, 4) NOT NULL,
    balance_after NUMERIC(19, 4) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_ledger_entries_direction CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT chk_ledger_entries_amount_positive CHECK (amount > 0),
    CONSTRAINT fk_ledger_entries_journal
        FOREIGN KEY (journal_id) REFERENCES journal_transactions (id) ON DELETE RESTRICT,
    CONSTRAINT fk_ledger_entries_account
        FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE RESTRICT
);

CREATE INDEX idx_ledger_entries_account_created_at
    ON ledger_entries (account_id, created_at DESC);

CREATE INDEX idx_ledger_entries_journal_id
    ON ledger_entries (journal_id);

-- Idempotent platform system account seeds for default INR currency.
INSERT INTO accounts (account_number, owner_user_id, merchant_id, account_type, currency, balance, status, version)
VALUES
    ('SYS-CLEARING-INR', NULL, NULL, 'SYSTEM_CLEARING', 'INR', 0.0000, 'ACTIVE', 0),
    ('SYS-FEE-REVENUE-INR', NULL, NULL, 'SYSTEM_FEE_REVENUE', 'INR', 0.0000, 'ACTIVE', 0),
    ('SYS-SETTLEMENT-INR', NULL, NULL, 'SYSTEM_SETTLEMENT', 'INR', 0.0000, 'ACTIVE', 0)
ON CONFLICT (account_number) DO NOTHING;
