-- Company-owned reusable display units plus optional per-product secondary units.
-- `products.unit` remains the GST UQC and the primary stock unit. User labels
-- always map to an existing UQC; no new GST unit code is inferred here.
ALTER TABLE products ADD COLUMN primary_unit_label TEXT NOT NULL DEFAULT '';
ALTER TABLE products ADD COLUMN secondary_unit_label TEXT NOT NULL DEFAULT '';
ALTER TABLE products ADD COLUMN secondary_unit_uqc TEXT NOT NULL DEFAULT '';
ALTER TABLE products ADD COLUMN secondary_to_primary_milli INTEGER
  CHECK (secondary_to_primary_milli IS NULL OR secondary_to_primary_milli BETWEEN 1 AND 9007199254740991);

UPDATE products SET primary_unit_label = unit WHERE primary_unit_label = '';

CREATE TABLE IF NOT EXISTS company_units (
  company_id TEXT NOT NULL,
  id TEXT NOT NULL CHECK (length(trim(id)) BETWEEN 1 AND 128),
  name TEXT NOT NULL CHECK (length(trim(name)) BETWEEN 1 AND 40),
  uqc TEXT NOT NULL CHECK (uqc IN (
    'PCS', 'KGS', 'GMS', 'LTR', 'MLT', 'MTR', 'BOX', 'PAC', 'BAG', 'DOZ',
    'BTL', 'TUB', 'SET', 'PRS', 'NOS', 'NA'
  )),
  is_active INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (company_id, id),
  UNIQUE (company_id, name COLLATE NOCASE)
);

CREATE INDEX IF NOT EXISTS company_units_active_idx
  ON company_units(company_id, is_active, name COLLATE NOCASE);
