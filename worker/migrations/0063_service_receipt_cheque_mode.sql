-- Extend service receipt settlement while preserving receipt and TDS evidence.
-- Child receipt references are deferred only for this same-name table rebuild;
-- the identifiers are copied unchanged before the migration transaction ends.
PRAGMA defer_foreign_keys = ON;

CREATE TABLE service_receipts_new (
  client_ref TEXT PRIMARY KEY,
  company_id TEXT NOT NULL DEFAULT 'default',
  source TEXT NOT NULL DEFAULT 'web',
  receipt_no TEXT NOT NULL,
  receipt_date TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  is_advance INTEGER NOT NULL DEFAULT 1 CHECK (is_advance IN (0, 1)),
  receipt_mode TEXT NOT NULL CHECK (receipt_mode IN ('cash', 'bank', 'cheque')),
  advance_tax_basis TEXT NOT NULL DEFAULT 'INCLUSIVE' CHECK (advance_tax_basis IN ('INCLUSIVE', 'EXCLUSIVE')),
  gst_rate_bps INTEGER NOT NULL DEFAULT 0 CHECK (gst_rate_bps >= 0),
  engagement_type_code TEXT,
  client_name TEXT NOT NULL DEFAULT '',
  client_gstin TEXT,
  place_of_supply TEXT,
  taxable_paise INTEGER NOT NULL DEFAULT 0 CHECK (taxable_paise >= 0),
  cgst_paise INTEGER NOT NULL DEFAULT 0 CHECK (cgst_paise >= 0),
  sgst_paise INTEGER NOT NULL DEFAULT 0 CHECK (sgst_paise >= 0),
  igst_paise INTEGER NOT NULL DEFAULT 0 CHECK (igst_paise >= 0),
  received_paise INTEGER NOT NULL DEFAULT 0 CHECK (received_paise >= 0),
  narration TEXT NOT NULL DEFAULT '',
  actor_id TEXT,
  business_date TEXT,
  voucher_id INTEGER REFERENCES vouchers(id),
  invoice_ref TEXT,
  gross_settled_paise INTEGER NOT NULL DEFAULT 0 CHECK (gross_settled_paise >= 0),
  tds_deducted_paise INTEGER NOT NULL DEFAULT 0 CHECK (tds_deducted_paise >= 0),
  deductor_ref TEXT,
  tds_event_date TEXT,
  tds_reconciliation_status TEXT NOT NULL DEFAULT 'NOT_APPLICABLE'
    CHECK (tds_reconciliation_status IN ('NOT_APPLICABLE', 'PENDING', 'PARTIAL', 'MATCHED', 'MISMATCH')),
  request_fingerprint TEXT
);

INSERT INTO service_receipts_new (
  client_ref, company_id, source, receipt_no, receipt_date, is_advance, receipt_mode,
  advance_tax_basis, gst_rate_bps, engagement_type_code, client_name, client_gstin,
  place_of_supply, taxable_paise, cgst_paise, sgst_paise, igst_paise, received_paise,
  narration, actor_id, business_date, voucher_id, invoice_ref, gross_settled_paise,
  tds_deducted_paise, deductor_ref, tds_event_date, tds_reconciliation_status,
  request_fingerprint
)
SELECT client_ref, company_id, source, receipt_no, receipt_date, is_advance, receipt_mode,
       advance_tax_basis, gst_rate_bps, engagement_type_code, client_name, client_gstin,
       place_of_supply, taxable_paise, cgst_paise, sgst_paise, igst_paise, received_paise,
       narration, actor_id, business_date, voucher_id, invoice_ref, gross_settled_paise,
       tds_deducted_paise, deductor_ref, tds_event_date, tds_reconciliation_status,
       request_fingerprint
  FROM service_receipts;

DROP TABLE service_receipts;
ALTER TABLE service_receipts_new RENAME TO service_receipts;
CREATE UNIQUE INDEX service_receipts_no_idx ON service_receipts (receipt_no);
CREATE INDEX service_receipts_company_date_idx ON service_receipts (company_id, receipt_date DESC);
CREATE INDEX service_receipts_company_invoice_idx ON service_receipts (company_id, invoice_ref, receipt_date DESC);
CREATE INDEX service_receipts_tds_status_idx ON service_receipts (company_id, tds_reconciliation_status);
