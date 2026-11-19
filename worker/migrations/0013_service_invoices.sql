-- Phase 3 Step 1: point-in-time service invoice.
--
-- Additive. The first service-billing migration that a POSTING path uses. It
-- adds the service-invoice document tables and a number series; the posting of
-- the balanced voucher is done in code (reusing the tested saleVoucherLines),
-- gated so it only runs for an APPROVED engagement type on a confirmed
-- accounting framework (migration 0012 + src/services.js). It does NOT itself
-- post anything.
--
-- Scope: POINT_IN_TIME recognition only (CA answer Q1, docs/answer.md). Revenue
-- is recognised at the invoice, exactly like a service-only sale today:
--   Dr Sundry Debtors / Cr Service Income / Cr Output GST / Round Off.
-- Over-time accrual, WIP, advances, TDS receipts, deferred/AMC are LATER steps.
--
-- MONEY INTEGER PAISE. GST per LINE (a service invoice may mix SACs/rates).

CREATE TABLE IF NOT EXISTS service_invoices (
  -- Device/client-generated idempotency key, like sales.client_ref. The retry
  -- of a lost response collides here and returns duplicate:true.
  client_ref        TEXT    PRIMARY KEY,
  company_id        TEXT    NOT NULL DEFAULT 'default',
  source            TEXT    NOT NULL DEFAULT 'web',
  invoice_no        TEXT    NOT NULL,
  invoice_date      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  -- The engagement type this invoice bills under; it must be APPROVED at post
  -- time (enforced in code). Recorded for audit and later recognition work.
  engagement_type_code TEXT NOT NULL,
  -- The recognition method frozen at posting (POINT_IN_TIME for this step).
  recognition_method TEXT   NOT NULL,
  client_name       TEXT    NOT NULL DEFAULT '',
  client_gstin      TEXT,
  -- Buyer's state code; equal to seller => CGST+SGST, else IGST.
  place_of_supply   TEXT,
  taxable_paise     INTEGER NOT NULL DEFAULT 0 CHECK (taxable_paise >= 0),
  cgst_paise        INTEGER NOT NULL DEFAULT 0 CHECK (cgst_paise >= 0),
  sgst_paise        INTEGER NOT NULL DEFAULT 0 CHECK (sgst_paise >= 0),
  igst_paise        INTEGER NOT NULL DEFAULT 0 CHECK (igst_paise >= 0),
  round_off_paise   INTEGER NOT NULL DEFAULT 0,
  total_paise       INTEGER NOT NULL DEFAULT 0 CHECK (total_paise >= 0),
  narration         TEXT    NOT NULL DEFAULT '',
  actor_id          TEXT,
  business_date     TEXT,
  voucher_id        INTEGER REFERENCES vouchers(id)
);

CREATE UNIQUE INDEX IF NOT EXISTS service_invoices_no_idx
  ON service_invoices (invoice_no);
CREATE INDEX IF NOT EXISTS service_invoices_company_date_idx
  ON service_invoices (company_id, invoice_date DESC);

CREATE TABLE IF NOT EXISTS service_invoice_lines (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  invoice_ref   TEXT    NOT NULL REFERENCES service_invoices(client_ref),
  product_id    TEXT    NOT NULL REFERENCES products(id),
  -- Copied, not joined: the invoice must read correctly years later even after
  -- the service item is renamed or reclassified.
  name          TEXT    NOT NULL,
  sac_code      TEXT    NOT NULL DEFAULT '',
  qty           INTEGER NOT NULL CHECK (qty > 0),
  rate_paise    INTEGER NOT NULL CHECK (rate_paise >= 0),
  gst_rate_bps  INTEGER NOT NULL DEFAULT 0,
  taxable_paise INTEGER NOT NULL DEFAULT 0 CHECK (taxable_paise >= 0),
  cgst_paise    INTEGER NOT NULL DEFAULT 0 CHECK (cgst_paise >= 0),
  sgst_paise    INTEGER NOT NULL DEFAULT 0 CHECK (sgst_paise >= 0),
  igst_paise    INTEGER NOT NULL DEFAULT 0 CHECK (igst_paise >= 0),
  -- TDS section applicable to this line (resolved from service_tds_map / the
  -- engagement default). Recorded for the later TDS-receipt step; not posted here.
  tds_section_code TEXT
);

CREATE INDEX IF NOT EXISTS service_invoice_lines_invoice_idx
  ON service_invoice_lines (invoice_ref);

-- Service invoices get their own GST invoice-number series so they do not share
-- a counter with product sales. Default 'SV'.
INSERT OR IGNORE INTO settings (key, value) VALUES
  ('service_invoice_series', 'SV');
