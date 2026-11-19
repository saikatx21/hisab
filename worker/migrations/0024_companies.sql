-- Company registry for client-created, server-scoped tenants.
--
-- Existing rows keep the historical `default` company. New clients create a
-- company first; auth sessions then carry the company id and every request is
-- scoped from that server-owned session context.

CREATE TABLE IF NOT EXISTS companies (
  id          TEXT PRIMARY KEY,
  code        TEXT NOT NULL UNIQUE,
  legal_name  TEXT NOT NULL,
  is_active   INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  created_at  TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT OR IGNORE INTO companies (id, code, legal_name)
VALUES ('default', 'default', 'Default company');

CREATE UNIQUE INDEX IF NOT EXISTS idx_companies_code
  ON companies (code);
