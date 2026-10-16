-- Phase 5 slice 6: persisted sales belong to the selected entity.
-- Keep the existing globally unique references for legacy clients, while
-- storing the server-derived entity on the financial document and its direct
-- payment/refund headers.

ALTER TABLE sales ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE sale_payments ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE credit_notes ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';

CREATE INDEX IF NOT EXISTS sales_company_sold_at_idx
  ON sales (company_id, sold_at DESC);

CREATE INDEX IF NOT EXISTS sale_payments_company_sale_idx
  ON sale_payments (company_id, sale_ref);

CREATE INDEX IF NOT EXISTS credit_notes_company_date_idx
  ON credit_notes (company_id, note_date DESC);
