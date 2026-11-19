-- F34/F35: a real audit log, and primary-admin transfer.
--
-- The draft audit_log in 0006 is explicitly dead (userauth.js's own header
-- comment: "Deliberately SEPARATE from the deferred draft auth.js... This
-- file is the real, tested implementation"). This is that real table,
-- scoped to the actually-live auth_users/companies, not the dead draft's
-- users/roles.
--
-- Append-only by convention (no UPDATE/DELETE route is ever added) — an
-- audit log that can be edited after the fact isn't one.

CREATE TABLE IF NOT EXISTS audit_log (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL DEFAULT 'default',
  actor_user_id INTEGER REFERENCES auth_users(id), -- NULL for till/legacy-token actions
  action        TEXT    NOT NULL,   -- e.g. 'fixed_asset.depreciate', 'loan.payment', 'party.delete'
  entity_type   TEXT    NOT NULL,
  entity_id     TEXT,
  detail        TEXT    NOT NULL DEFAULT '', -- short free text, never a dump of a card/password field
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_audit_log_company_date
  ON audit_log (company_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_audit_log_entity
  ON audit_log (company_id, entity_type, entity_id);

-- Primary-admin transfer: the CURRENT owner designates a different existing
-- admin as owner. No new concept beyond the role column that already exists
-- (0018) — this is just a controlled role swap, auditable via the row above,
-- never a role a user can grant themselves.
