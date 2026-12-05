CREATE TABLE bidder_behavior_profiles (
    bidder_id UUID PRIMARY KEY,
    total_bids BIGINT NOT NULL DEFAULT 0,
    won_auctions BIGINT NOT NULL DEFAULT 0,
    win_rate NUMERIC(5, 4) NOT NULL DEFAULT 0,
    seller_bid_counts JSONB NOT NULL DEFAULT '{}'::jsonb,
    known_ips JSONB NOT NULL DEFAULT '[]'::jsonb,
    known_devices JSONB NOT NULL DEFAULT '[]'::jsonb,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE fraud_alerts (
    id UUID PRIMARY KEY,
    auction_id UUID NOT NULL,
    seller_id UUID NOT NULL,
    suspect_bidder_id UUID NOT NULL,
    risk_score INT NOT NULL CHECK (risk_score BETWEEN 0 AND 100),
    flags JSONB NOT NULL,
    explanation TEXT NOT NULL,
    recommended_action VARCHAR(30) NOT NULL CHECK (recommended_action IN ('MONITOR', 'FREEZE_AUCTION')),
    graph_snapshot JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED', 'DISMISSED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_fraud_alerts_auction ON fraud_alerts (auction_id, created_at DESC);

CREATE TABLE dlq_messages (
    id UUID PRIMARY KEY,
    original_topic VARCHAR(150) NOT NULL,
    dlt_topic VARCHAR(150) NOT NULL,
    partition_id INT NOT NULL,
    offset_id BIGINT NOT NULL,
    message_key VARCHAR(150),
    payload JSONB NOT NULL,
    exception_message TEXT,
    stack_trace TEXT,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'REPLAYED', 'COMPENSATED', 'IGNORED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    resolved_at TIMESTAMPTZ
);

CREATE INDEX idx_dlq_status_created ON dlq_messages (status, created_at DESC);
