-- Phase 5: named users and revocable sessions.
--
-- Additive and ledger-neutral. This migration deliberately does not use the
-- deferred 0006_user_rbac_audit.sql draft. Roles map to server-side
-- permissions in src/userauth.js; the client never supplies permissions.

CREATE TABLE IF NOT EXISTS auth_users (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id      TEXT    NOT NULL DEFAULT 'default',
  username        TEXT    NOT NULL,
  password_hash   TEXT    NOT NULL,
  role            TEXT    NOT NULL DEFAULT 'sales'
                  CHECK (role IN ('owner', 'admin', 'accountant', 'sales', 'inventory', 'auditor')),
  display_name    TEXT    NOT NULL DEFAULT '',
  is_active       INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  failed_attempts INTEGER NOT NULL DEFAULT 0 CHECK (failed_attempts >= 0),
  locked_until    TEXT,
  actor_id        INTEGER,
  created_at      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS auth_users_company_username_idx
  ON auth_users (company_id, username);

CREATE TABLE IF NOT EXISTS auth_sessions (
  token_hash  TEXT    PRIMARY KEY,
  user_id     INTEGER NOT NULL,
  company_id  TEXT    NOT NULL DEFAULT 'default',
  created_at  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  expires_at  TEXT    NOT NULL,
  revoked_at  TEXT,
  ip_address  TEXT,
  user_agent  TEXT,
  FOREIGN KEY (user_id) REFERENCES auth_users(id)
);

CREATE INDEX IF NOT EXISTS auth_sessions_user_idx
  ON auth_sessions (user_id);

CREATE INDEX IF NOT EXISTS auth_sessions_expiry_idx
  ON auth_sessions (expires_at);
