-- Phase 3 Step 4: TDS-adjusted service receipts and reviewed 26AS matches.
--
-- Additive only. The receipt route posts the balanced Bank/TDS Receivable/
-- Debtors entry; this migration writes no vouchers. TDS amounts are what the
-- client declares, not values recomputed from a configured rate.
--
-- The canonical CA determination books TDS Receivable at receipt time and
-- tracks 26AS/AIS reconciliation separately. The original receipt and voucher
-- remain immutable; a later correction needs a separately reviewed reversal.

ALTER TABLE service_receipts ADD COLUMN invoice_ref TEXT;
ALTER TABLE service_receipts ADD COLUMN gross_settled_paise INTEGER NOT NULL DEFAULT 0
  CHECK (gross_settled_paise >= 0);
ALTER TABLE service_receipts ADD COLUMN tds_deducted_paise INTEGER NOT NULL DEFAULT 0
  CHECK (tds_deducted_paise >= 0);
ALTER TABLE service_receipts ADD COLUMN deductor_ref TEXT;
ALTER TABLE service_receipts ADD COLUMN tds_event_date TEXT;
ALTER TABLE service_receipts ADD COLUMN tds_reconciliation_status TEXT NOT NULL DEFAULT 'NOT_APPLICABLE'
  CHECK (tds_reconciliation_status IN ('NOT_APPLICABLE', 'PENDING', 'PARTIAL', 'MATCHED', 'MISMATCH'));
ALTER TABLE service_receipts ADD COLUMN request_fingerprint TEXT;

UPDATE service_receipts
   SET gross_settled_paise = received_paise
 WHERE gross_settled_paise = 0;

CREATE INDEX IF NOT EXISTS service_receipts_company_invoice_idx
  ON service_receipts (company_id, invoice_ref, receipt_date DESC);
CREATE INDEX IF NOT EXISTS service_receipts_tds_status_idx
  ON service_receipts (company_id, tds_reconciliation_status);

CREATE TABLE IF NOT EXISTS tds_receipt_allocations (
  id                    INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id            TEXT    NOT NULL DEFAULT 'default',
  receipt_ref           TEXT    NOT NULL REFERENCES service_receipts(client_ref),
  invoice_ref           TEXT    NOT NULL REFERENCES service_invoices(client_ref),
  invoice_line_id       INTEGER NOT NULL REFERENCES service_invoice_lines(id),
  deductor_ref          TEXT    NOT NULL,
  payee_type            TEXT    NOT NULL DEFAULT 'any'
                        CHECK (payee_type IN ('individual_huf', 'other', 'any')),
  tds_section_code      TEXT    NOT NULL,
  payment_code          TEXT    NOT NULL,
  tds_rate_bps          INTEGER NOT NULL CHECK (tds_rate_bps >= 0),
  certificate_no        TEXT,
  tds_event_date        TEXT    NOT NULL,
  tds_base_paise        INTEGER NOT NULL CHECK (tds_base_paise >= 0),
  tds_deducted_paise    INTEGER NOT NULL CHECK (tds_deducted_paise >= 0),
  gross_allocated_paise INTEGER NOT NULL CHECK (gross_allocated_paise >= 0),
  deduction_basis       TEXT    NOT NULL
                        CHECK (deduction_basis IN ('GST_EXCLUSIVE', 'GST_INCLUSIVE', 'NOT_APPLICABLE')),
  reconciliation_status TEXT    NOT NULL DEFAULT 'PENDING'
                        CHECK (reconciliation_status IN ('PENDING', 'PARTIAL', 'MATCHED', 'MISMATCH')),
  matched_paise         INTEGER NOT NULL DEFAULT 0 CHECK (matched_paise >= 0),
  created_at            TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (tds_deducted_paise <= gross_allocated_paise),
  CHECK (matched_paise <= tds_deducted_paise)
);

CREATE UNIQUE INDEX IF NOT EXISTS tds_receipt_allocations_line_idx
  ON tds_receipt_allocations (company_id, receipt_ref, invoice_line_id);
CREATE INDEX IF NOT EXISTS tds_receipt_allocations_receipt_idx
  ON tds_receipt_allocations (company_id, receipt_ref);
CREATE INDEX IF NOT EXISTS tds_receipt_allocations_invoice_idx
  ON tds_receipt_allocations (company_id, invoice_ref);
CREATE INDEX IF NOT EXISTS tds_receipt_allocations_status_idx
  ON tds_receipt_allocations (company_id, reconciliation_status);

CREATE TABLE IF NOT EXISTS tds_reconciliation_events (
  reconciliation_ref TEXT PRIMARY KEY,
  company_id         TEXT NOT NULL DEFAULT 'default',
  receipt_ref        TEXT NOT NULL REFERENCES service_receipts(client_ref),
  financial_year     TEXT NOT NULL,
  quarter            TEXT NOT NULL CHECK (quarter IN ('Q1', 'Q2', 'Q3', 'Q4')),
  deductor_tan       TEXT NOT NULL,
  statement_ref      TEXT NOT NULL,
  statement_date     TEXT NOT NULL,
  actor_id           TEXT,
  business_date      TEXT,
  created_at         TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS tds_reconciliation_statement_idx
  ON tds_reconciliation_events (company_id, statement_ref);
CREATE INDEX IF NOT EXISTS tds_reconciliation_receipt_idx
  ON tds_reconciliation_events (company_id, receipt_ref);

CREATE TABLE IF NOT EXISTS tds_reconciliation_event_lines (
  event_ref       TEXT    NOT NULL REFERENCES tds_reconciliation_events(reconciliation_ref),
  allocation_id   INTEGER NOT NULL REFERENCES tds_receipt_allocations(id),
  matched_paise   INTEGER NOT NULL CHECK (matched_paise > 0),
  PRIMARY KEY (event_ref, allocation_id)
);
