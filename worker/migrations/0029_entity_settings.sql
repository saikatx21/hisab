-- Phase 5 slice 1: settings are part of the selected entity boundary.
-- The legacy `settings` table remains as the single-company compatibility store
-- until the rest of the financial tables are migrated.

CREATE TABLE IF NOT EXISTS entity_settings (
  company_id TEXT NOT NULL,
  key        TEXT NOT NULL,
  value      TEXT NOT NULL,
  updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (company_id, key)
);

CREATE INDEX IF NOT EXISTS entity_settings_company_idx
  ON entity_settings (company_id, key);
