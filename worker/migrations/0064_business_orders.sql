-- Non-posting sale/purchase orders for order transaction and item reports.
-- Orders do not affect stock, tax, or the ledger; invoice/GRN conversion is a
-- separate workflow and is not implied by creating an order.
CREATE TABLE business_orders (
  id TEXT PRIMARY KEY NOT NULL,
  company_id TEXT NOT NULL,
  order_type TEXT NOT NULL CHECK (order_type IN ('sale', 'purchase')),
  party_id INTEGER NOT NULL,
  order_date TEXT NOT NULL,
  delivery_date TEXT,
  status TEXT NOT NULL DEFAULT 'open' CHECK (status IN ('open', 'cancelled')),
  subtotal_paise INTEGER NOT NULL CHECK (subtotal_paise >= 0),
  client_ref TEXT NOT NULL,
  request_fingerprint TEXT NOT NULL,
  actor_user_id TEXT,
  cancelled_at TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, id),
  UNIQUE (company_id, client_ref),
  CHECK (length(trim(client_ref)) BETWEEN 1 AND 128),
  CHECK (cancelled_at IS NULL OR status = 'cancelled'),
  FOREIGN KEY (party_id) REFERENCES parties(id)
);

CREATE TABLE business_order_lines (
  company_id TEXT NOT NULL,
  order_id TEXT NOT NULL,
  line_no INTEGER NOT NULL CHECK (line_no > 0),
  product_id TEXT NOT NULL,
  product_name TEXT NOT NULL,
  unit TEXT NOT NULL,
  quantity_milli INTEGER NOT NULL CHECK (quantity_milli > 0),
  unit_price_paise INTEGER NOT NULL CHECK (unit_price_paise >= 0),
  line_subtotal_paise INTEGER NOT NULL CHECK (line_subtotal_paise >= 0),
  PRIMARY KEY (order_id, line_no),
  FOREIGN KEY (company_id, order_id) REFERENCES business_orders(company_id, id) ON DELETE CASCADE,
  FOREIGN KEY (product_id) REFERENCES products(id)
);

CREATE TABLE business_order_events (
  id TEXT PRIMARY KEY NOT NULL,
  company_id TEXT NOT NULL,
  order_id TEXT NOT NULL,
  event_type TEXT NOT NULL CHECK (event_type IN ('created', 'cancelled')),
  actor_user_id TEXT,
  detail TEXT NOT NULL DEFAULT '',
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, order_id, event_type),
  FOREIGN KEY (company_id, order_id) REFERENCES business_orders(company_id, id) ON DELETE CASCADE
);

CREATE INDEX business_orders_company_type_date_idx
  ON business_orders (company_id, order_type, order_date DESC, id DESC);
CREATE INDEX business_orders_company_status_idx
  ON business_orders (company_id, status, order_date DESC);
CREATE INDEX business_orders_company_party_idx
  ON business_orders (company_id, party_id, order_date DESC);
CREATE INDEX business_order_lines_company_product_idx
  ON business_order_lines (company_id, product_id, order_id);
CREATE INDEX business_order_events_company_order_idx
  ON business_order_events (company_id, order_id, created_at DESC);

CREATE TRIGGER business_orders_no_delete
BEFORE DELETE ON business_orders
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'business orders are immutable; cancel an open order instead');
END;

CREATE TRIGGER business_orders_cancel_only
BEFORE UPDATE ON business_orders
WHEN NOT (
  OLD.status = 'open' AND NEW.status = 'cancelled' AND NEW.cancelled_at IS NOT NULL
  AND NEW.id = OLD.id AND NEW.company_id = OLD.company_id AND NEW.order_type = OLD.order_type
  AND NEW.party_id = OLD.party_id AND NEW.order_date = OLD.order_date
  AND NEW.delivery_date IS OLD.delivery_date AND NEW.subtotal_paise = OLD.subtotal_paise
  AND NEW.client_ref = OLD.client_ref AND NEW.request_fingerprint = OLD.request_fingerprint
  AND NEW.actor_user_id IS OLD.actor_user_id AND NEW.created_at = OLD.created_at
)
BEGIN
  SELECT RAISE(ABORT, 'business orders are immutable; only open-order cancellation is allowed');
END;

CREATE TRIGGER business_order_lines_no_update
BEFORE UPDATE ON business_order_lines
BEGIN
  SELECT RAISE(ABORT, 'business order lines are immutable');
END;

CREATE TRIGGER business_order_lines_no_delete
BEFORE DELETE ON business_order_lines
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'business order lines are immutable');
END;

CREATE TRIGGER business_order_events_no_update
BEFORE UPDATE ON business_order_events
BEGIN
  SELECT RAISE(ABORT, 'business order events are append-only');
END;

CREATE TRIGGER business_order_events_no_delete
BEFORE DELETE ON business_order_events
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'business order events are append-only');
END;
