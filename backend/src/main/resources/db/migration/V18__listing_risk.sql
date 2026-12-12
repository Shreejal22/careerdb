-- F12: Listing Risk Checker (stores hash, score, risk level, and signal metadata only; never full listing text)

CREATE TABLE listing_check (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    text_hash VARCHAR(64) NOT NULL,
    risk_level VARCHAR(10) NOT NULL CHECK (risk_level IN ('LOW', 'MEDIUM', 'HIGH')),
    risk_score DOUBLE PRECISION NOT NULL,
    signals JSONB NOT NULL,
    model_version VARCHAR(50) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_listing_check_user_created ON listing_check (user_id, created_at DESC);
