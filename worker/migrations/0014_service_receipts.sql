-- Phase 3 Step 3: service advance receipt (GST on receipt).
--
-- Additive. Records money received from a customer for services. The step this
-- migration supports is the ADVANCE/retainer received BEFORE supply: GST is
-- payable on receipt (CA answer Q3, s.13(2) CGST Act), the advance itself is a
-- liability, and a Receipt Voucher (s.31(3)(d)) is issued. The balanced journal
-- is posted in code; this migration posts nothing.
--
--   Dr Bank/Cash
--      Cr Advance from Customer   (taxable value)
--      Cr Output CGST/SGST or IGST (tax on the advance)
--
-- Revenue is NOT recognised here — that happens when the service invoice adjusts
-- the advance (a later step). The advance stays a liability until then.
--
-- MONEY INTEGER PAISE. advance_tax_basis follows CA Q3: INCLUSIVE by default
-- (tax back-calculated from the gross received), EXCLUSIVE when the terms quote
-- the amount net of GST.

CREATE TABLE IF NOT EXISTS service_receipts (
  client_ref        TEXT    PRIMARY KEY,
  company_id        TEXT    NOT NULL DEFAULT 'default',
  source            TEXT    NOT NULL DEFAULT 'web',
  receipt_no        TEXT    NOT NULL,
  receipt_date      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  -- 1 = advance (not yet matched to an invoice). This step only creates advances;
  -- against-invoice receipts are a later step. Kept as a column so that step is
  -- additive.
  is_advance        INTEGER NOT NULL DEFAULT 1 CHECK (is_advance IN (0, 1)),
  -- Where the money landed. cash | bank only — an advance is real money in, not
  -- a credit settlement.
  receipt_mode      TEXT    NOT NULL CHECK (receipt_mode IN ('cash', 'bank')),
  -- INCLUSIVE | EXCLUSIVE (CA Q3). Drives how taxable/tax were derived.
  advance_tax_basis TEXT    NOT NULL DEFAULT 'INCLUSIVE'
                    CHECK (advance_tax_basis IN ('INCLUSIVE', 'EXCLUSIVE')),
  -- SAC rate used, and the engagement the advance is against (for later matching).
  gst_rate_bps      INTEGER NOT NULL DEFAULT 0 CHECK (gst_rate_bps >= 0),
  engagement_type_code TEXT,
  client_name       TEXT    NOT NULL DEFAULT '',
  client_gstin      TEXT,
  place_of_supply   TEXT,
  -- The split actually posted. received = taxable + tax (INCLUSIVE: received is
  -- the gross and taxable+tax back-calculate to it; EXCLUSIVE: taxable is the
  -- quoted amount and received = taxable + tax).
  taxable_paise     INTEGER NOT NULL DEFAULT 0 CHECK (taxable_paise >= 0),
  cgst_paise        INTEGER NOT NULL DEFAULT 0 CHECK (cgst_paise >= 0),
  sgst_paise        INTEGER NOT NULL DEFAULT 0 CHECK (sgst_paise >= 0),
  igst_paise        INTEGER NOT NULL DEFAULT 0 CHECK (igst_paise >= 0),
  received_paise    INTEGER NOT NULL DEFAULT 0 CHECK (received_paise >= 0),
  narration         TEXT    NOT NULL DEFAULT '',
  actor_id          TEXT,
  business_date     TEXT,
  voucher_id        INTEGER REFERENCES vouchers(id)
);

CREATE UNIQUE INDEX IF NOT EXISTS service_receipts_no_idx
  ON service_receipts (receipt_no);
CREATE INDEX IF NOT EXISTS service_receipts_company_date_idx
  ON service_receipts (company_id, receipt_date DESC);

-- Receipt vouchers get their own number series (s.31(3)(d) requires a serial).
-- Default 'RV'.
INSERT OR IGNORE INTO settings (key, value) VALUES
  ('receipt_voucher_series', 'RV');
