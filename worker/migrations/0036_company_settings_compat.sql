-- Production compatibility: the deployed entity-scope schema kept the legacy
-- settings table global, while the company-session Worker reads settings by
-- (company_id, key). Preserve every existing value under the historical
-- default company and make the key tenant-safe for new companies.

ALTER TABLE settings RENAME TO settings_legacy_0036;

CREATE TABLE settings (
  company_id TEXT NOT NULL DEFAULT 'default',
  key        TEXT NOT NULL,
  value      TEXT NOT NULL,
  PRIMARY KEY (company_id, key)
);

INSERT INTO settings (company_id, key, value)
  SELECT 'default', key, value FROM settings_legacy_0036;

DROP TABLE settings_legacy_0036;

CREATE INDEX IF NOT EXISTS settings_company_key_idx
  ON settings (company_id, key);
