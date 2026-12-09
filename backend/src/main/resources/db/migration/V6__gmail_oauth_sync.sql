-- V6: 1-Click Gmail OAuth Auto-Sync for VCB & MoMo Alert Emails

CREATE TABLE gmail_sync_connections (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL UNIQUE REFERENCES users (id) ON DELETE CASCADE,
    gmail_email VARCHAR(255) NOT NULL,
    encrypted_access_token TEXT,
    encrypted_refresh_token TEXT NOT NULL,
    token_expires_at TIMESTAMPTZ,
    sync_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    last_synced_at TIMESTAMPTZ,
    last_sync_status VARCHAR(32) NOT NULL DEFAULT 'CONNECTED',
    last_sync_message TEXT,
    total_emails_synced INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE gmail_processed_messages (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    gmail_message_id VARCHAR(128) NOT NULL,
    provider_code VARCHAR(32),
    ingestion_status VARCHAR(64) NOT NULL,
    journal_entry_id UUID,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_gmail_processed_user_msg UNIQUE (user_id, gmail_message_id)
);

CREATE INDEX idx_gpm_user_processed_at
    ON gmail_processed_messages (user_id, processed_at DESC);
