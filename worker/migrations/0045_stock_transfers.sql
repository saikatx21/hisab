-- F23: stock transfer between locations + serial number tracking.
--
-- A transfer is not a sale and not a purchase — no COGS, no voucher (see
-- fifo.js planTransfer: cost moves with the stock, unchanged). This table is
-- the audit trail for what fifo.js already knows how to plan.
--
-- Serial tracking is a nullable column on the existing allocation tables
-- rather than a new table: a serial number is a property of ONE UNIT within
-- a lot, and stock_lots/cogs_allocations already track quantity-level
-- consumption. Adding serial_no here means "this specific unit" without
-- duplicating the FIFO machinery for serial-tracked items.

CREATE TABLE IF NOT EXISTS stock_transfers (
  id                 INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id         TEXT    NOT NULL DEFAULT 'default',
  product_id         TEXT    NOT NULL REFERENCES products(id),
  from_location_id   TEXT    NOT NULL REFERENCES locations(id),
  to_location_id     TEXT    NOT NULL REFERENCES locations(id),
  qty                INTEGER NOT NULL CHECK (qty > 0),
  cost_paise         INTEGER NOT NULL CHECK (cost_paise >= 0),
  txn_date           TEXT    NOT NULL,
  narration          TEXT    NOT NULL DEFAULT '',
  client_ref         TEXT    NOT NULL,
  actor_id           TEXT,
  business_date      TEXT,
  created_at         TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (from_location_id <> to_location_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_stock_transfers_company_clientref
  ON stock_transfers (company_id, client_ref);

CREATE INDEX IF NOT EXISTS idx_stock_transfers_product_date
  ON stock_transfers (company_id, product_id, txn_date);

-- Serial numbers for items that need unit-level tracking (IMEI etc). One row
-- per physical unit, created when it enters stock (opening/purchase/transfer-
-- in) and marked sold when a sale consumes it. Nullable product-level: most
-- items never get a row here, which is the common case and costs nothing.
CREATE TABLE IF NOT EXISTS item_serials (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL DEFAULT 'default',
  product_id    TEXT    NOT NULL REFERENCES products(id),
  serial_no     TEXT    NOT NULL,
  location_id   TEXT    REFERENCES locations(id), -- NULL once sold
  status        TEXT    NOT NULL DEFAULT 'in_stock' CHECK (status IN ('in_stock', 'sold')),
  lot_id        INTEGER REFERENCES stock_lots(id),
  sale_ref      TEXT,
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- A serial number is unique per company (never reused across two different
-- physical units, even of the same product).
CREATE UNIQUE INDEX IF NOT EXISTS idx_item_serials_company_serial
  ON item_serials (company_id, serial_no);

CREATE INDEX IF NOT EXISTS idx_item_serials_product_status
  ON item_serials (company_id, product_id, status);
