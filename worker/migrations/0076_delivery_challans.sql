-- Delivery Challans move company-owned FIFO stock into a dedicated transit
-- location. This is a stock transfer only: it does not post a sale, GST, or COGS.
ALTER TABLE locations ADD COLUMN location_role TEXT NOT NULL DEFAULT 'stock'
  CHECK (location_role IN ('stock', 'delivery_transit'));

CREATE UNIQUE INDEX locations_company_delivery_transit_idx
  ON locations (company_id) WHERE location_role = 'delivery_transit';

CREATE TABLE delivery_challan_sequences (
  company_id TEXT NOT NULL,
  financial_year TEXT NOT NULL,
  last_number INTEGER NOT NULL CHECK (last_number > 0),
  PRIMARY KEY (company_id, financial_year)
);

CREATE TABLE delivery_challans (
  id TEXT PRIMARY KEY NOT NULL,
  company_id TEXT NOT NULL,
  party_id INTEGER NOT NULL REFERENCES parties(id),
  client_ref TEXT NOT NULL,
  financial_year TEXT NOT NULL,
  serial_number INTEGER NOT NULL CHECK (serial_number > 0),
  challan_number TEXT NOT NULL,
  issue_date TEXT NOT NULL,
  purpose TEXT NOT NULL,
  narration TEXT NOT NULL DEFAULT '',
  request_fingerprint TEXT NOT NULL,
  actor_user_id INTEGER,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, client_ref),
  UNIQUE (company_id, financial_year, serial_number),
  UNIQUE (company_id, challan_number),
  CHECK (length(trim(client_ref)) BETWEEN 1 AND 128),
  CHECK (length(trim(purpose)) BETWEEN 1 AND 120),
  CHECK (length(trim(narration)) <= 500)
);

CREATE INDEX delivery_challans_company_date_idx
  ON delivery_challans (company_id, issue_date DESC, serial_number DESC);

CREATE TABLE delivery_challan_lines (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  challan_id TEXT NOT NULL REFERENCES delivery_challans(id),
  line_no INTEGER NOT NULL CHECK (line_no > 0),
  product_id TEXT NOT NULL REFERENCES products(id),
  product_name TEXT NOT NULL,
  hsn_or_sac TEXT,
  unit TEXT NOT NULL,
  from_location_id TEXT NOT NULL REFERENCES locations(id),
  transit_location_id TEXT NOT NULL REFERENCES locations(id),
  quantity_milli INTEGER NOT NULL CHECK (quantity_milli > 0),
  fifo_cost_paise INTEGER NOT NULL CHECK (fifo_cost_paise >= 0),
  UNIQUE (company_id, challan_id, line_no)
);

CREATE INDEX delivery_challan_lines_company_challan_idx
  ON delivery_challan_lines (company_id, challan_id, line_no);

CREATE TRIGGER delivery_challans_no_update
BEFORE UPDATE ON delivery_challans
BEGIN
  SELECT RAISE(ABORT, 'delivery challans are immutable');
END;

CREATE TRIGGER delivery_challans_no_delete
BEFORE DELETE ON delivery_challans
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'delivery challans are immutable');
END;

CREATE TRIGGER delivery_challan_lines_no_update
BEFORE UPDATE ON delivery_challan_lines
BEGIN
  SELECT RAISE(ABORT, 'delivery challan lines are immutable');
END;

CREATE TRIGGER delivery_challan_lines_no_delete
BEFORE DELETE ON delivery_challan_lines
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'delivery challan lines are immutable');
END;
