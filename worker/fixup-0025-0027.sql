-- One-off reconciliation for the pos-hybrid production D1 database only.
-- This database already went through an earlier, differently-numbered
-- "entity scope" migration track (0024_einvoice_evidence.sql through
-- 0035_financial_year_lock_immutability.sql, applied 2026-10-16/17) that
-- added company_id to most of the same tables 0025/0026/0027 target, under
-- different migration filenames no longer in this repo. This file closes
-- the five genuinely-missing columns, adds their indexes, drops the
-- conflicting dead-draft audit_log (confirmed 0 rows), and records
-- 0025/0026/0027 as applied so `wrangler d1 migrations apply` resumes
-- cleanly at 0038. Not a repo migration — do not add to migrations/.

ALTER TABLE sale_lines         ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE cogs_allocations   ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE voucher_lines      ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE credit_note_lines  ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE return_allocations ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';

CREATE INDEX IF NOT EXISTS sale_lines_company_sale_idx ON sale_lines (company_id, sale_ref, id);
CREATE INDEX IF NOT EXISTS voucher_lines_company_voucher_idx ON voucher_lines (company_id, voucher_id);
CREATE INDEX IF NOT EXISTS credit_note_lines_company_note_idx ON credit_note_lines (company_id, note_ref);
CREATE INDEX IF NOT EXISTS return_allocations_company_line_idx ON return_allocations (company_id, credit_note_line_id);
CREATE INDEX IF NOT EXISTS credit_notes_company_sale_idx ON credit_notes (company_id, sale_ref);

DROP TABLE IF EXISTS audit_log;

INSERT INTO d1_migrations (name, applied_at) VALUES
  ('0025_core_catalog_company_scope.sql', CURRENT_TIMESTAMP),
  ('0026_core_financial_company_scope.sql', CURRENT_TIMESTAMP),
  ('0027_credit_note_company_scope.sql', CURRENT_TIMESTAMP);
