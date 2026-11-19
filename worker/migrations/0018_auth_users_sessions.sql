-- Phase 5: real server-side login/session foundation.
--
-- Additive. Introduces named users with hashed passwords and revocable,
-- server-side sessions, so later beta slices (party, stock UI, geofencing) have
-- genuine authenticated identities instead of the two shared legacy tokens.
--
-- This migration posts NOTHING: no vouchers, no accounts, no money. Auth is
-- orthogonal to the ledger. It does not touch, replace, or depend on the
-- deferred Phase-5 DRAFT migration 0006 (users/roles/audit), which stays dead.
--
-- Design notes:
--   * Passwords are stored only as a PBKDF2-SHA-256 hash string (salt + params
--     embedded). The plaintext never touches the database.
--   * Sessions are opaque random tokens; only a SHA-256 hash of the token is
--     stored (token_hash), so a database leak cannot resurrect live sessions.
--     Sessions are revocable (revoked_at) and expiring (expires_at) — unlike a
--     stateless JWT — which matters for a system that moves money.
--   * company_id is present from day one (default 'default', matching the
--     current single-company deployment) so Phase-6 multi-company is not blocked.
--   * username is unique PER COMPANY, not globally.
--   * role is a coarse string here (owner|admin|accountant|sales|inventory|
--     auditor). Fine-grained permission rows are a later RBAC slice; the server
--     maps role -> permission list in code for now.

CREATE TABLE IF NOT EXISTS auth_users (
  id             INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id     TEXT    NOT NULL DEFAULT 'default',
  username       TEXT    NOT NULL,
  password_hash  TEXT    NOT NULL,
  role           TEXT    NOT NULL DEFAULT 'sales'
                 CHECK (role IN ('owner', 'admin', 'accountant', 'sales', 'inventory', 'auditor')),
  display_name   TEXT    NOT NULL DEFAULT '',
  is_active      INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  -- Brute-force dampening. failed_attempts resets to 0 on a good login;
  -- locked_until (ISO-8601 UTC) blocks login while in the future.
  failed_attempts INTEGER NOT NULL DEFAULT 0 CHECK (failed_attempts >= 0),
  locked_until   TEXT,
  -- Phase-3 actor/business-date seam convention, kept for audit continuity.
  actor_id       INTEGER,
  created_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Username is unique within a company (not across the whole deployment).
CREATE UNIQUE INDEX IF NOT EXISTS idx_auth_users_company_username
  ON auth_users (company_id, username);

CREATE TABLE IF NOT EXISTS auth_sessions (
  -- Only the hash of the bearer token is stored. The raw token is returned to
  -- the client exactly once, at login.
  token_hash   TEXT    PRIMARY KEY,
  user_id      INTEGER NOT NULL,
  company_id   TEXT    NOT NULL DEFAULT 'default',
  created_at   TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  expires_at   TEXT    NOT NULL,
  revoked_at   TEXT,
  ip_address   TEXT,
  user_agent   TEXT,
  FOREIGN KEY (user_id) REFERENCES auth_users (id)
);

CREATE INDEX IF NOT EXISTS idx_auth_sessions_user
  ON auth_sessions (user_id);

CREATE INDEX IF NOT EXISTS idx_auth_sessions_expiry
  ON auth_sessions (expires_at);
