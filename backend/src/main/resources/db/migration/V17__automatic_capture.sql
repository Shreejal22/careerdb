-- F11: Automatic Capture (Gmail OAuth, privacy-preserving email signals, review queue, extension tokens)

CREATE TABLE email_connection (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    provider VARCHAR(20) NOT NULL DEFAULT 'GMAIL',
    encrypted_refresh_token BYTEA NOT NULL,
    token_iv BYTEA NOT NULL,
    scope TEXT NOT NULL,
    connected_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_sync_at TIMESTAMPTZ,
    sync_cursor TEXT,
    UNIQUE (user_id, provider)
);

CREATE TABLE email_signal (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    message_hash VARCHAR(64) NOT NULL,
    sender_domain VARCHAR(255) NOT NULL,
    signal_type VARCHAR(40) NOT NULL CHECK (
        signal_type IN ('applied_confirmation', 'acknowledged', 'rejection', 'interview_invite', 'offer', 'other')
    ),
    confidence DOUBLE PRECISION NOT NULL,
    matched_application_id UUID REFERENCES job_application(id) ON DELETE SET NULL,
    needs_review BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, message_hash)
);

CREATE INDEX idx_email_signal_user_created ON email_signal (user_id, created_at DESC);

CREATE TABLE review_queue_item (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    item_type VARCHAR(40) NOT NULL CHECK (item_type IN ('APPLICATION_MATCH', 'EMAIL_SIGNAL')),
    source_kind VARCHAR(30) NOT NULL DEFAULT 'EMAIL' CHECK (source_kind IN ('EMAIL', 'EXTENSION')),
    payload JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMPTZ
);

CREATE INDEX idx_review_queue_user_status ON review_queue_item (user_id, status, created_at DESC);

CREATE TABLE extension_token (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    label VARCHAR(100) NOT NULL DEFAULT 'Browser Extension',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revoked_at TIMESTAMPTZ
);

CREATE INDEX idx_extension_token_user ON extension_token (user_id, created_at DESC);
