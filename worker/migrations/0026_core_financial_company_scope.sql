-- Second tenant data slice: core documents, postings, numbering and settings.
-- Existing rows belong to the historical default company. The Worker supplies
-- the company marker from its server-side deployment/session context; clients
-- never submit this value.

ALTER TABLE sales ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE sale_lines ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE cogs_allocations ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE sale_payments ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE vouchers ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE voucher_lines ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';
ALTER TABLE invoice_series RENAME TO invoice_series_legacy_0026;
CREATE TABLE invoice_series (
  company_id TEXT NOT NULL DEFAULT 'default',
  series TEXT NOT NULL,
  fy TEXT NOT NULL,
  last_no INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (company_id, series, fy)
);
INSERT INTO invoice_series (company_id, series, fy, last_no)
  SELECT 'default', series, fy, last_no FROM invoice_series_legacy_0026;
DROP TABLE invoice_series_legacy_0026;

ALTER TABLE settings RENAME TO settings_legacy_0026;
CREATE TABLE settings (
  company_id TEXT NOT NULL DEFAULT 'default',
  key TEXT NOT NULL,
  value TEXT NOT NULL,
  PRIMARY KEY (company_id, key)
);
INSERT INTO settings (company_id, key, value)
  SELECT 'default', key, value FROM settings_legacy_0026;
DROP TABLE settings_legacy_0026;

DROP INDEX IF EXISTS sales_invoice_no_idx;
CREATE UNIQUE INDEX IF NOT EXISTS sales_company_invoice_no_idx
  ON sales (company_id, invoice_no) WHERE invoice_no IS NOT NULL;

CREATE INDEX IF NOT EXISTS sales_company_date_idx
  ON sales (company_id, sold_at DESC);
CREATE INDEX IF NOT EXISTS sale_lines_company_sale_idx
  ON sale_lines (company_id, sale_ref, id);
CREATE INDEX IF NOT EXISTS sale_payments_company_sale_idx
  ON sale_payments (company_id, sale_ref);
CREATE INDEX IF NOT EXISTS vouchers_company_date_idx
  ON vouchers (company_id, date DESC);
CREATE INDEX IF NOT EXISTS voucher_lines_company_voucher_idx
  ON voucher_lines (company_id, voucher_id);
