-- Company-scoped, date-effective product GST rates used by offline invoice calculation.
-- Existing catalog rates become the bootstrap baseline on migration day IST.
CREATE TABLE product_gst_rate_history (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  product_id TEXT NOT NULL REFERENCES products(id),
  gst_rate_bps INTEGER NOT NULL CHECK (gst_rate_bps >= 0),
  effective_from TEXT NOT NULL CHECK (length(effective_from) = 10),
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, product_id, effective_from)
);

CREATE INDEX product_gst_rate_history_company_product_date_idx
  ON product_gst_rate_history (company_id, product_id, effective_from, id);

INSERT INTO product_gst_rate_history (company_id, product_id, gst_rate_bps, effective_from)
SELECT company_id, id, gst_rate_bps, date('now', '+5 hours', '+30 minutes')
  FROM products;

-- Keep newly created or rate-edited catalog rows in the history used by offline clients.
CREATE TRIGGER products_gst_rate_history_insert
AFTER INSERT ON products
BEGIN
  INSERT INTO product_gst_rate_history (company_id, product_id, gst_rate_bps, effective_from)
  VALUES (NEW.company_id, NEW.id, NEW.gst_rate_bps, date('now', '+5 hours', '+30 minutes'))
  ON CONFLICT(company_id, product_id, effective_from) DO UPDATE SET gst_rate_bps = excluded.gst_rate_bps;
END;

CREATE TRIGGER products_gst_rate_history_update
AFTER UPDATE OF gst_rate_bps ON products
WHEN OLD.gst_rate_bps <> NEW.gst_rate_bps
BEGIN
  INSERT INTO product_gst_rate_history (company_id, product_id, gst_rate_bps, effective_from)
  VALUES (NEW.company_id, NEW.id, NEW.gst_rate_bps, date('now', '+5 hours', '+30 minutes'))
  ON CONFLICT(company_id, product_id, effective_from) DO UPDATE SET gst_rate_bps = excluded.gst_rate_bps;
END;
