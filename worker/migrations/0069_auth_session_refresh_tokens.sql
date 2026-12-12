-- Keep long-idle app sessions recoverable without extending an expired access
-- token. Raw refresh credentials are returned once; only their hashes are
-- stored in D1. A short previous-token grace window covers lost responses.
ALTER TABLE auth_sessions ADD COLUMN refresh_token_hash TEXT;
ALTER TABLE auth_sessions ADD COLUMN refresh_expires_at TEXT;
ALTER TABLE auth_sessions ADD COLUMN previous_refresh_token_hash TEXT;
ALTER TABLE auth_sessions ADD COLUMN previous_refresh_valid_until TEXT;

CREATE UNIQUE INDEX IF NOT EXISTS idx_auth_sessions_refresh_token_hash
  ON auth_sessions(refresh_token_hash)
  WHERE refresh_token_hash IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS idx_auth_sessions_previous_refresh_token_hash
  ON auth_sessions(previous_refresh_token_hash)
  WHERE previous_refresh_token_hash IS NOT NULL;
