-- Phase 5: financial-year numbering must be isolated per entity.
-- Existing rows belong to the legacy/default company marker until a reviewed
-- data migration assigns them to a named entity.

CREATE TABLE invoice_series_entity_scoped (
  company_id TEXT NOT NULL DEFAULT 'default',
  series TEXT NOT NULL,
  fy TEXT NOT NULL,
  last_no INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (company_id, series, fy)
);

INSERT INTO invoice_series_entity_scoped (company_id, series, fy, last_no)
SELECT 'default', series, fy, last_no FROM invoice_series;

DROP TABLE invoice_series;
ALTER TABLE invoice_series_entity_scoped RENAME TO invoice_series;

CREATE INDEX invoice_series_company_idx
  ON invoice_series (company_id, series, fy);

-- Document numbers may repeat across isolated entities while remaining unique
-- within one entity's series. Replace the legacy global indexes only after all
-- participating tables have their additive company marker.
DROP INDEX IF EXISTS sales_invoice_no_idx;
CREATE UNIQUE INDEX sales_company_invoice_no_idx
  ON sales (company_id, invoice_no) WHERE invoice_no IS NOT NULL;

DROP INDEX IF EXISTS service_invoices_no_idx;
CREATE UNIQUE INDEX service_invoices_company_no_idx
  ON service_invoices (company_id, invoice_no) WHERE invoice_no IS NOT NULL;

DROP INDEX IF EXISTS service_receipts_no_idx;
CREATE UNIQUE INDEX service_receipts_company_no_idx
  ON service_receipts (company_id, receipt_no) WHERE receipt_no IS NOT NULL;

DROP INDEX IF EXISTS credit_notes_note_no_idx;
CREATE UNIQUE INDEX credit_notes_company_no_idx
  ON credit_notes (company_id, note_no) WHERE note_no IS NOT NULL;

DROP INDEX IF EXISTS purchase_debit_notes_no_idx;
CREATE UNIQUE INDEX purchase_debit_notes_company_no_idx
  ON purchase_debit_notes (company_id, note_no);
