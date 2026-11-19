-- Third tenant data slice: sales returns and credit-note provenance.
-- Existing rows belong to the historical default company.

ALTER TABLE credit_notes ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE credit_note_lines ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE return_allocations ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';

DROP INDEX IF EXISTS credit_notes_note_no_idx;
CREATE UNIQUE INDEX IF NOT EXISTS credit_notes_company_note_no_idx
  ON credit_notes (company_id, note_no) WHERE note_no IS NOT NULL;
CREATE INDEX IF NOT EXISTS credit_notes_company_sale_idx
  ON credit_notes (company_id, sale_ref);
CREATE INDEX IF NOT EXISTS credit_notes_company_date_idx
  ON credit_notes (company_id, note_date DESC);
CREATE INDEX IF NOT EXISTS credit_note_lines_company_note_idx
  ON credit_note_lines (company_id, note_ref);
CREATE INDEX IF NOT EXISTS return_allocations_company_line_idx
  ON return_allocations (company_id, credit_note_line_id);
