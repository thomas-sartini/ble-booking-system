-- Invitations (FR-01.01): the invited user does not exist yet, so the token cannot live in one_time_token.
-- Only the SHA-256 hash of the token is stored. An invitation is open while used_at and revoked_at are NULL and
-- expires_at is in the future.
CREATE TABLE invitation (
    id BIGSERIAL PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    created_by_user_id BIGINT REFERENCES "user"(id) ON DELETE SET NULL,
    used_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ
);

CREATE INDEX idx_invitation_email_lower ON invitation (LOWER(email));

-- Password reset tokens (purpose PASSWORD_RESET) are looked up by their hash.
CREATE INDEX idx_one_time_token_hash ON one_time_token (token_hash);
