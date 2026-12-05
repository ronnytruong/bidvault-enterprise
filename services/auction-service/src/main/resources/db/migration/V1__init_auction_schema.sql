CREATE TABLE auctions (
    id UUID PRIMARY KEY,
    seller_id UUID NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT NOT NULL,
    category VARCHAR(100) NOT NULL,
    image_urls JSONB NOT NULL,
    start_price NUMERIC(19, 4) NOT NULL CHECK (start_price > 0),
    current_price NUMERIC(19, 4) NOT NULL CHECK (current_price >= start_price),
    step_price NUMERIC(19, 4) NOT NULL CHECK (step_price > 0),
    winner_id UUID,
    status VARCHAR(30) NOT NULL CHECK (status IN ('DRAFT', 'PENDING_REVIEW', 'SCHEDULED', 'ACTIVE', 'FROZEN', 'ENDED', 'SETTLED')),
    start_time TIMESTAMPTZ NOT NULL,
    end_time TIMESTAMPTZ NOT NULL,
    remaining_duration_ms BIGINT,
    anti_snipe_count INT NOT NULL DEFAULT 0 CHECK (anti_snipe_count >= 0),
    max_anti_snipe_count INT NOT NULL DEFAULT 10 CHECK (max_anti_snipe_count >= 0),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_auctions_status_end_time ON auctions (status, end_time);
CREATE INDEX idx_auctions_status_start_time ON auctions (status, start_time);

CREATE TABLE proxy_bids (
    auction_id UUID NOT NULL REFERENCES auctions(id),
    user_id UUID NOT NULL,
    max_amount NUMERIC(19, 4) NOT NULL CHECK (max_amount > 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (auction_id, user_id)
);

CREATE TABLE bids (
    id UUID PRIMARY KEY,
    auction_id UUID NOT NULL REFERENCES auctions(id),
    bidder_id UUID NOT NULL,
    amount NUMERIC(19, 4) NOT NULL CHECK (amount > 0),
    is_auto_bid BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(20) NOT NULL CHECK (status IN ('ACCEPTED', 'REJECTED', 'COMPENSATED')),
    ip_address VARCHAR(45),
    device_fingerprint VARCHAR(128),
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_bids_auction_created ON bids (auction_id, created_at DESC);

CREATE TABLE saga_transactions (
    id UUID PRIMARY KEY,
    type VARCHAR(50) NOT NULL CHECK (type IN ('PLACE_BID_SAGA', 'SETTLEMENT_SAGA')),
    aggregate_id UUID NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(30) NOT NULL CHECK (status IN ('STARTED', 'COMPLETED', 'COMPENSATING', 'COMPENSATED', 'FAILED')),
    error_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_saga_aggregate_type ON saga_transactions (aggregate_id, type);

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    aggregate_type VARCHAR(100) NOT NULL,
    aggregate_id VARCHAR(100) NOT NULL,
    event_type VARCHAR(100) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
