CREATE TABLE wallets (
    user_id UUID PRIMARY KEY,
    wallet_type VARCHAR(30) NOT NULL DEFAULT 'USER'
        CHECK (wallet_type IN ('USER', 'SYSTEM_EXTERNAL_FUNDING', 'PLATFORM_ESCROW', 'PLATFORM_FEE')),
    available_balance NUMERIC(19, 4) NOT NULL,
    frozen_balance NUMERIC(19, 4) NOT NULL CHECK (frozen_balance >= 0),
    version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_wallet_available_non_negative
        CHECK (wallet_type = 'SYSTEM_EXTERNAL_FUNDING' OR available_balance >= 0)
);

CREATE TABLE auction_escrow_holds (
    auction_id UUID NOT NULL,
    user_id UUID NOT NULL,
    held_amount NUMERIC(19, 4) NOT NULL CHECK (held_amount >= 0),
    status VARCHAR(20) NOT NULL CHECK (status IN ('ACTIVE', 'RELEASED', 'CAPTURED')),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (auction_id, user_id)
);

CREATE INDEX idx_escrow_holds_status ON auction_escrow_holds (status);

CREATE TABLE ledger_entries (
    id UUID PRIMARY KEY,
    wallet_id UUID NOT NULL REFERENCES wallets(user_id),
    account_bucket VARCHAR(15) NOT NULL CHECK (account_bucket IN ('AVAILABLE', 'FROZEN')),
    entry_type VARCHAR(20) NOT NULL CHECK (entry_type IN ('DEPOSIT', 'WITHDRAW', 'HOLD', 'RELEASE', 'CAPTURE', 'FEE', 'PAYOUT')),
    direction VARCHAR(10) NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount NUMERIC(19, 4) NOT NULL CHECK (amount > 0),
    balance_after NUMERIC(19, 4) NOT NULL,
    reference_id UUID NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_ledger_idempotency
        UNIQUE (idempotency_key, wallet_id, account_bucket, entry_type, direction)
);

CREATE INDEX idx_ledger_wallet_created ON ledger_entries (wallet_id, created_at DESC);
CREATE INDEX idx_ledger_idem ON ledger_entries (idempotency_key);

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    aggregate_type VARCHAR(100) NOT NULL,
    aggregate_id VARCHAR(100) NOT NULL,
    event_type VARCHAR(100) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Seed 3 system wallets with deterministic UUIDs
INSERT INTO wallets (user_id, wallet_type, available_balance, frozen_balance, version)
VALUES
    ('00000000-0000-0000-0000-000000000001', 'SYSTEM_EXTERNAL_FUNDING', 0.0000, 0.0000, 0),
    ('00000000-0000-0000-0000-000000000002', 'PLATFORM_ESCROW', 0.0000, 0.0000, 0),
    ('00000000-0000-0000-0000-000000000003', 'PLATFORM_FEE', 0.0000, 0.0000, 0)
ON CONFLICT (user_id) DO NOTHING;
