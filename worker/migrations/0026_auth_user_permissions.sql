-- Phase 5: per-user permission overrides and authentication audit evidence.
--
-- The role baseline remains server-controlled in src/userauth.js. These rows
-- only add an explicit grant or revoke for one user; the client never supplies
-- an effective permission set. This migration does not touch ledger tables.

CREATE TABLE IF NOT EXISTS auth_user_permission_overrides (
  user_id       INTEGER NOT NULL,
  permission_code TEXT    NOT NULL,
  effect        TEXT    NOT NULL CHECK (effect IN ('grant', 'revoke')),
  created_by    INTEGER,
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (user_id, permission_code),
  FOREIGN KEY (user_id) REFERENCES auth_users(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS auth_user_permission_overrides_code_idx
  ON auth_user_permission_overrides (permission_code, effect);

CREATE TABLE IF NOT EXISTS auth_audit_events (
  id           INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id   TEXT    NOT NULL,
  actor_user_id INTEGER,
  action       TEXT    NOT NULL,
  target_user_id INTEGER,
  before_json  TEXT,
  after_json   TEXT,
  created_at   TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (actor_user_id) REFERENCES auth_users(id),
  FOREIGN KEY (target_user_id) REFERENCES auth_users(id)
);

CREATE INDEX IF NOT EXISTS auth_audit_events_company_idx
  ON auth_audit_events (company_id, created_at DESC, id DESC);
