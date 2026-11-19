-- First tenant data slice: catalog and FIFO lots.
-- Existing rows belong to the historical default company. New companies start
-- with an empty catalog and stock balance.

ALTER TABLE products ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE stock_lots ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';

CREATE INDEX IF NOT EXISTS products_company_active_idx
  ON products (company_id, is_active, name);
CREATE INDEX IF NOT EXISTS stock_lots_company_product_fifo_idx
  ON stock_lots (company_id, product_id, received_at, id);
