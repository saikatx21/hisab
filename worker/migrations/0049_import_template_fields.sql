-- Fields required by the supplied item and party import templates.
-- This migration is additive and posts no financial entries.
ALTER TABLE products ADD COLUMN purchase_price_paise INTEGER
  CHECK (purchase_price_paise IS NULL OR purchase_price_paise >= 0);
ALTER TABLE products ADD COLUMN discount_type TEXT
  CHECK (discount_type IS NULL OR length(discount_type) <= 40);
-- Kept as a validated decimal string because the template's Discount Type
-- defines its unit and the user asked to store this setting without applying
-- it automatically to taxable sale amounts.
ALTER TABLE products ADD COLUMN sale_discount TEXT
  CHECK (sale_discount IS NULL OR length(sale_discount) <= 32);
ALTER TABLE products ADD COLUMN minimum_stock_qty INTEGER
  CHECK (minimum_stock_qty IS NULL OR minimum_stock_qty >= 0);
ALTER TABLE products ADD COLUMN default_location_id TEXT REFERENCES locations(id);

ALTER TABLE parties ADD COLUMN shipping_address TEXT;

CREATE INDEX IF NOT EXISTS products_company_min_stock_idx
  ON products (company_id, is_active, minimum_stock_qty);
