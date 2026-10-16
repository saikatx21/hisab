-- Phase 5 slice 8: stock lots belong to the selected entity.

ALTER TABLE stock_lots ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';

CREATE INDEX IF NOT EXISTS stock_lots_company_fifo_idx
  ON stock_lots (company_id, product_id, received_at, id);
