-- Phase 2: linked supplier returns and debit notes.
--
-- This migration is additive. It does not edit an applied migration and it does
-- not activate the deferred 0006 identity/RBAC draft. Existing purchase rows
-- receive a default company marker but no guessed returnable tax evidence;
-- only purchases recorded after the new writer is deployed are returnable.

-- A Worker/D1 binding is the current server-side company boundary. The client
-- never supplies this value. A later shared-database tenant design can replace
-- this with an authenticated company context without changing the debit-note
-- document shape.
ALTER TABLE purchases ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE purchases ADD COLUMN supplier_state TEXT;
ALTER TABLE purchases ADD COLUMN registration_snapshot TEXT NOT NULL DEFAULT 'regular'
  CHECK (registration_snapshot IN ('regular', 'composition', 'unregistered'));
ALTER TABLE purchases ADD COLUMN input_tax_creditable INTEGER NOT NULL DEFAULT 1
  CHECK (input_tax_creditable IN (0, 1));

CREATE INDEX IF NOT EXISTS purchases_company_idx ON purchases (company_id, id);

-- Frozen line evidence. The original tax split and carrying cost are copied
-- into counters so later setting changes cannot alter a supplier return.
ALTER TABLE purchase_lines ADD COLUMN cgst_paise INTEGER NOT NULL DEFAULT 0
  CHECK (cgst_paise >= 0);
ALTER TABLE purchase_lines ADD COLUMN sgst_paise INTEGER NOT NULL DEFAULT 0
  CHECK (sgst_paise >= 0);
ALTER TABLE purchase_lines ADD COLUMN igst_paise INTEGER NOT NULL DEFAULT 0
  CHECK (igst_paise >= 0);
ALTER TABLE purchase_lines ADD COLUMN stock_cost_paise INTEGER NOT NULL DEFAULT 0
  CHECK (stock_cost_paise >= 0);
ALTER TABLE purchase_lines ADD COLUMN returnable_qty INTEGER NOT NULL DEFAULT 0
  CHECK (returnable_qty >= 0);
ALTER TABLE purchase_lines ADD COLUMN taxable_returnable_paise INTEGER NOT NULL DEFAULT 0
  CHECK (taxable_returnable_paise >= 0);
ALTER TABLE purchase_lines ADD COLUMN cgst_returnable_paise INTEGER NOT NULL DEFAULT 0
  CHECK (cgst_returnable_paise >= 0);
ALTER TABLE purchase_lines ADD COLUMN sgst_returnable_paise INTEGER NOT NULL DEFAULT 0
  CHECK (sgst_returnable_paise >= 0);
ALTER TABLE purchase_lines ADD COLUMN igst_returnable_paise INTEGER NOT NULL DEFAULT 0
  CHECK (igst_returnable_paise >= 0);
ALTER TABLE purchase_lines ADD COLUMN stock_cost_returnable_paise INTEGER NOT NULL DEFAULT 0
  CHECK (stock_cost_returnable_paise >= 0);

CREATE INDEX IF NOT EXISTS purchase_lines_returnable_idx
  ON purchase_lines (purchase_id, returnable_qty);

-- One linked supplier debit note per idempotency key. The request fingerprint
-- distinguishes a lost-response retry from reusing a key for another document.
CREATE TABLE IF NOT EXISTS purchase_debit_notes (
  client_ref            TEXT PRIMARY KEY,
  company_id            TEXT NOT NULL DEFAULT 'default',
  source                TEXT NOT NULL DEFAULT 'web',
  note_no               TEXT NOT NULL,
  note_date             TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  purchase_id           INTEGER NOT NULL REFERENCES purchases(id),
  original_supplier_name TEXT NOT NULL DEFAULT '',
  original_supplier_gstin TEXT,
  original_supplier_inv_no TEXT,
  original_invoice_date TEXT NOT NULL,
  reason                TEXT NOT NULL,
  registration          TEXT NOT NULL,
  supplier_state        TEXT,
  input_tax_creditable  INTEGER NOT NULL CHECK (input_tax_creditable IN (0, 1)),
  taxable_paise         INTEGER NOT NULL DEFAULT 0 CHECK (taxable_paise >= 0),
  cgst_paise            INTEGER NOT NULL DEFAULT 0 CHECK (cgst_paise >= 0),
  sgst_paise            INTEGER NOT NULL DEFAULT 0 CHECK (sgst_paise >= 0),
  igst_paise            INTEGER NOT NULL DEFAULT 0 CHECK (igst_paise >= 0),
  stock_cost_paise      INTEGER NOT NULL DEFAULT 0 CHECK (stock_cost_paise >= 0),
  total_paise           INTEGER NOT NULL DEFAULT 0 CHECK (total_paise >= 0),
  request_fingerprint   TEXT NOT NULL,
  narration             TEXT NOT NULL DEFAULT '',
  actor_id              TEXT,
  business_date         TEXT
);

CREATE UNIQUE INDEX IF NOT EXISTS purchase_debit_notes_no_idx
  ON purchase_debit_notes (note_no);
CREATE INDEX IF NOT EXISTS purchase_debit_notes_company_date_idx
  ON purchase_debit_notes (company_id, note_date DESC);
CREATE INDEX IF NOT EXISTS purchase_debit_notes_purchase_idx
  ON purchase_debit_notes (purchase_id);

CREATE TABLE IF NOT EXISTS purchase_debit_note_lines (
  id                  INTEGER PRIMARY KEY AUTOINCREMENT,
  note_ref            TEXT NOT NULL REFERENCES purchase_debit_notes(client_ref),
  purchase_line_id    INTEGER NOT NULL REFERENCES purchase_lines(id),
  product_id          TEXT NOT NULL REFERENCES products(id),
  name                TEXT NOT NULL,
  tax_code            TEXT NOT NULL DEFAULT '',
  unit                TEXT NOT NULL DEFAULT 'PCS',
  qty                 INTEGER NOT NULL CHECK (qty > 0),
  gst_rate_bps        INTEGER NOT NULL DEFAULT 0,
  taxable_paise       INTEGER NOT NULL DEFAULT 0 CHECK (taxable_paise >= 0),
  cgst_paise          INTEGER NOT NULL DEFAULT 0 CHECK (cgst_paise >= 0),
  sgst_paise          INTEGER NOT NULL DEFAULT 0 CHECK (sgst_paise >= 0),
  igst_paise          INTEGER NOT NULL DEFAULT 0 CHECK (igst_paise >= 0),
  stock_cost_paise    INTEGER NOT NULL DEFAULT 0 CHECK (stock_cost_paise >= 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS purchase_debit_note_lines_key_idx
  ON purchase_debit_note_lines (note_ref, purchase_line_id);
CREATE INDEX IF NOT EXISTS purchase_debit_note_lines_note_idx
  ON purchase_debit_note_lines (note_ref);

CREATE TABLE IF NOT EXISTS purchase_return_allocations (
  id                    INTEGER PRIMARY KEY AUTOINCREMENT,
  debit_note_line_id    INTEGER NOT NULL REFERENCES purchase_debit_note_lines(id),
  purchase_line_id      INTEGER NOT NULL REFERENCES purchase_lines(id),
  lot_id                INTEGER NOT NULL REFERENCES stock_lots(id),
  qty                   INTEGER NOT NULL CHECK (qty > 0),
  cost_paise            INTEGER NOT NULL CHECK (cost_paise >= 0),
  mode                  TEXT NOT NULL CHECK (mode = 'original_lot')
);

CREATE INDEX IF NOT EXISTS purchase_return_allocations_line_idx
  ON purchase_return_allocations (debit_note_line_id);
CREATE INDEX IF NOT EXISTS purchase_return_allocations_source_idx
  ON purchase_return_allocations (purchase_line_id, lot_id);

INSERT OR IGNORE INTO settings (key, value) VALUES
  ('debit_note_series', 'DN');
