CREATE TABLE refresh_tokens (
    refresh_token_id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    token_value TEXT NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6)
);

CREATE UNIQUE INDEX ux_refresh_tokens_token_value_active
    ON refresh_tokens (token_value) WHERE deleted_at IS NULL;

CREATE INDEX ix_refresh_tokens_user_active
    ON refresh_tokens (user_id, expires_at) WHERE deleted_at IS NULL;

CREATE INDEX ix_refresh_tokens_expires
    ON refresh_tokens (expires_at) WHERE deleted_at IS NULL;

CREATE TABLE phone_verifications (
    phone_verification_id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    code VARCHAR(6) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6)
);

CREATE UNIQUE INDEX ux_phone_verifications_user_active
    ON phone_verifications (user_id) WHERE deleted_at IS NULL;

CREATE INDEX ix_phone_verifications_expires
    ON phone_verifications (expires_at) WHERE deleted_at IS NULL;
