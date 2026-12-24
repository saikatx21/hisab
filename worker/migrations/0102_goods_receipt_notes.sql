-- Record stock receipt and provisional FIFO cost before the supplier invoice.
-- Source rows are immutable; later invoice matching/variance is recorded by a
-- separate approval event and never rewrites the original GRN.
CREATE TABLE goods_receipts (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  client_ref TEXT NOT NULL,
  business_date TEXT NOT NULL,
  supplier_name TEXT NOT NULL,
  party_id INTEGER,
  total_cost_paise INTEGER NOT NULL CHECK (total_cost_paise >= 0),
  request_fingerprint TEXT NOT NULL,
  actor_id INTEGER,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, id),
  UNIQUE (company_id, client_ref),
  CHECK (length(trim(client_ref)) BETWEEN 1 AND 255),
  FOREIGN KEY (party_id) REFERENCES parties(id)
);

CREATE INDEX goods_receipts_company_date_idx
  ON goods_receipts(company_id, business_date DESC, id DESC);
CREATE INDEX goods_receipts_company_party_idx
  ON goods_receipts(company_id, party_id, business_date DESC);

CREATE TABLE goods_receipt_lines (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  goods_receipt_id INTEGER NOT NULL,
  line_no INTEGER NOT NULL CHECK (line_no > 0),
  product_id TEXT NOT NULL,
  quantity_milli INTEGER NOT NULL CHECK (quantity_milli > 0 AND quantity_milli <= 100000000),
  unit_cost_paise INTEGER NOT NULL CHECK (unit_cost_paise >= 0),
  cost_paise INTEGER NOT NULL CHECK (cost_paise >= 0),
  cost_source TEXT NOT NULL CHECK (cost_source IN ('approved_po', 'delivery_document', 'last_approved_invoice', 'cost_pending')),
  estimated INTEGER NOT NULL DEFAULT 0 CHECK (estimated IN (0, 1)),
  cost_status TEXT NOT NULL CHECK (cost_status IN ('ready', 'cost_pending')),
  owner_approved INTEGER NOT NULL DEFAULT 0 CHECK (owner_approved IN (0, 1)),
  owner_approval_reason TEXT,
  allow_pending_sale INTEGER NOT NULL DEFAULT 0 CHECK (allow_pending_sale IN (0, 1)),
  purchase_order_id TEXT,
  purchase_order_line_no INTEGER,
  source_document_ref TEXT,
  UNIQUE (company_id, goods_receipt_id, line_no),
  CHECK (
    (cost_source = 'cost_pending' AND unit_cost_paise = 0 AND cost_paise = 0 AND estimated = 0 AND cost_status = 'cost_pending')
    OR (cost_source <> 'cost_pending' AND cost_status = 'ready')
  ),
  CHECK ((purchase_order_id IS NULL) = (purchase_order_line_no IS NULL)),
  CHECK (owner_approved = 0 OR length(trim(owner_approval_reason)) BETWEEN 1 AND 500),
  FOREIGN KEY (company_id, goods_receipt_id) REFERENCES goods_receipts(company_id, id),
  FOREIGN KEY (product_id) REFERENCES products(id)
);

CREATE INDEX goods_receipt_lines_company_product_idx
  ON goods_receipt_lines(company_id, product_id, goods_receipt_id, line_no);
CREATE INDEX goods_receipt_lines_company_po_idx
  ON goods_receipt_lines(company_id, purchase_order_id, purchase_order_line_no);

ALTER TABLE stock_lots ADD COLUMN grn_line_id INTEGER;
ALTER TABLE stock_lots ADD COLUMN cost_pending INTEGER NOT NULL DEFAULT 0 CHECK (cost_pending IN (0, 1));
CREATE INDEX stock_lots_company_grn_line_idx
  ON stock_lots(company_id, grn_line_id);

CREATE TRIGGER stock_lots_grn_line_must_exist
BEFORE INSERT ON stock_lots
WHEN NEW.grn_line_id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM goods_receipt_lines
   WHERE id = NEW.grn_line_id AND company_id = NEW.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'stock lot GRN line must belong to its company');
END;
CREATE TRIGGER stock_lots_pending_cost_requires_grn
BEFORE INSERT ON stock_lots
WHEN NEW.cost_pending = 1 AND NEW.grn_line_id IS NULL
BEGIN
  SELECT RAISE(ABORT, 'cost-pending lot requires a GRN source');
END;

CREATE TRIGGER goods_receipts_no_update
BEFORE UPDATE ON goods_receipts
BEGIN
  SELECT RAISE(ABORT, 'goods receipt source is immutable');
END;
CREATE TRIGGER goods_receipts_no_delete
BEFORE DELETE ON goods_receipts
BEGIN
  SELECT RAISE(ABORT, 'goods receipt source is immutable');
END;
CREATE TRIGGER goods_receipt_lines_no_update
BEFORE UPDATE ON goods_receipt_lines
BEGIN
  SELECT RAISE(ABORT, 'goods receipt line source is immutable');
END;
CREATE TRIGGER goods_receipt_lines_no_delete
BEFORE DELETE ON goods_receipt_lines
BEGIN
  SELECT RAISE(ABORT, 'goods receipt line source is immutable');
END;
