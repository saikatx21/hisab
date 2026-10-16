-- Phase 5 slice 9: posted vouchers belong to the selected entity.

ALTER TABLE vouchers ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';

CREATE INDEX IF NOT EXISTS vouchers_company_date_idx
  ON vouchers (company_id, date DESC, id DESC);
