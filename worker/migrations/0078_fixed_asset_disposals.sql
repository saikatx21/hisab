-- Explicit fixed-asset disposal evidence. GST figures are entered from the
-- sale document and accountant-confirmed Section 18(6)/Rule 40 working; this
-- migration does not seed or guess a GST rate.
INSERT OR IGNORE INTO accounts (code, name, type) VALUES
  ('4210', 'Gain on Disposal of Fixed Assets', 'income'),
  ('5210', 'Loss on Disposal of Fixed Assets', 'expense');

CREATE TABLE fixed_asset_disposal_sequences (
  company_id TEXT NOT NULL,
  financial_year TEXT NOT NULL,
  last_number INTEGER NOT NULL CHECK (last_number > 0),
  PRIMARY KEY (company_id, financial_year)
);

CREATE TABLE fixed_asset_disposals (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  fixed_asset_id TEXT NOT NULL REFERENCES fixed_assets(id),
  party_id INTEGER REFERENCES parties(id),
  mode TEXT NOT NULL CHECK (mode IN ('cash', 'bank', 'upi', 'card', 'cheque', 'credit')),
  disposal_date TEXT NOT NULL,
  proceeds_paise INTEGER NOT NULL CHECK (proceeds_paise > 0),
  sale_cgst_paise INTEGER NOT NULL DEFAULT 0 CHECK (sale_cgst_paise >= 0),
  sale_sgst_paise INTEGER NOT NULL DEFAULT 0 CHECK (sale_sgst_paise >= 0),
  sale_igst_paise INTEGER NOT NULL DEFAULT 0 CHECK (sale_igst_paise >= 0),
  itc_claimed INTEGER NOT NULL CHECK (itc_claimed IN (0, 1)),
  itc_invoice_date TEXT,
  itc_original_paise INTEGER NOT NULL DEFAULT 0 CHECK (itc_original_paise >= 0),
  itc_reduced_paise INTEGER NOT NULL DEFAULT 0 CHECK (itc_reduced_paise >= 0),
  additional_cgst_paise INTEGER NOT NULL DEFAULT 0 CHECK (additional_cgst_paise >= 0),
  additional_sgst_paise INTEGER NOT NULL DEFAULT 0 CHECK (additional_sgst_paise >= 0),
  additional_igst_paise INTEGER NOT NULL DEFAULT 0 CHECK (additional_igst_paise >= 0),
  cost_paise INTEGER NOT NULL CHECK (cost_paise > 0),
  accumulated_depreciation_paise INTEGER NOT NULL CHECK (accumulated_depreciation_paise >= 0),
  carrying_value_paise INTEGER NOT NULL CHECK (carrying_value_paise >= 0),
  gain_paise INTEGER NOT NULL DEFAULT 0 CHECK (gain_paise >= 0),
  loss_paise INTEGER NOT NULL DEFAULT 0 CHECK (loss_paise >= 0),
  client_ref TEXT NOT NULL,
  voucher_ref TEXT NOT NULL,
  financial_year TEXT NOT NULL,
  serial_number INTEGER NOT NULL CHECK (serial_number > 0),
  disposal_number TEXT NOT NULL,
  request_fingerprint TEXT NOT NULL,
  actor_user_id INTEGER,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, fixed_asset_id),
  UNIQUE (company_id, client_ref),
  UNIQUE (company_id, financial_year, serial_number),
  UNIQUE (company_id, disposal_number),
  CHECK ((mode = 'credit' AND party_id IS NOT NULL) OR (mode != 'credit' AND party_id IS NULL)),
  CHECK (carrying_value_paise = cost_paise - accumulated_depreciation_paise),
  CHECK ((gain_paise = 0 AND loss_paise = carrying_value_paise - proceeds_paise) OR
         (loss_paise = 0 AND gain_paise = proceeds_paise - carrying_value_paise)),
  CHECK (itc_claimed = 1 OR (itc_invoice_date IS NULL AND itc_original_paise = 0 AND itc_reduced_paise = 0 AND
    additional_cgst_paise = 0 AND additional_sgst_paise = 0 AND additional_igst_paise = 0))
);

CREATE INDEX fixed_asset_disposals_company_date_idx
  ON fixed_asset_disposals (company_id, disposal_date DESC, id DESC);

CREATE TRIGGER fixed_asset_disposals_validate_active
BEFORE INSERT ON fixed_asset_disposals
WHEN NOT EXISTS (
  SELECT 1 FROM fixed_assets a
   WHERE a.id = NEW.fixed_asset_id AND a.company_id = NEW.company_id
     AND a.is_active = 1
     AND a.cost_paise = NEW.cost_paise
     AND a.accumulated_depreciation_paise = NEW.accumulated_depreciation_paise
)
BEGIN
  SELECT RAISE(ABORT, 'fixed asset is inactive or changed during disposal');
END;

CREATE TRIGGER fixed_asset_depreciations_reject_disposed
BEFORE INSERT ON fixed_asset_depreciations
WHEN EXISTS (
  SELECT 1 FROM fixed_asset_disposals d
   WHERE d.company_id = NEW.company_id AND d.fixed_asset_id = NEW.fixed_asset_id
)
BEGIN
  SELECT RAISE(ABORT, 'fixed asset is disposed');
END;

CREATE TRIGGER fixed_asset_disposals_no_update
BEFORE UPDATE ON fixed_asset_disposals
BEGIN
  SELECT RAISE(ABORT, 'fixed asset disposals are immutable');
END;

CREATE TRIGGER fixed_asset_disposals_no_delete
BEFORE DELETE ON fixed_asset_disposals
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'fixed asset disposals are immutable');
END;
