-- F2: multi-location stock.
--
-- `stock_lots` has no location dimension today — every lot is implicitly "the
-- one place this company keeps stock." Adding `location_id` additively, same
-- shape as 0025's company_id rollout: a NOT NULL column with a DEFAULT so
-- every existing lot stays valid, then a company-scoped "Main" location is
-- seeded and every pre-existing lot is backfilled onto it in this same
-- migration (not left to be reconciled later, since fifo.js's FIFO ordering
-- query would otherwise need to treat NULL and 'main' as equivalent, which is
-- exactly the kind of implicit special case this project's ledger code
-- avoids).
--
-- This migration posts NOTHING to the ledger.

CREATE TABLE IF NOT EXISTS locations (
  id          TEXT    PRIMARY KEY,
  company_id  TEXT    NOT NULL DEFAULT 'default',
  name        TEXT    NOT NULL,
  is_active   INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  created_at  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_locations_company_name
  ON locations (company_id, name);

-- One default location per company that already has stock_lots rows, so the
-- backfill below has somewhere to point every existing lot. A company with no
-- stock yet gets its "Main" location created on demand by the first location
-- list/create call instead (see locations.js), not seeded speculatively here.
INSERT INTO locations (id, company_id, name)
SELECT DISTINCT 'loc_main_' || company_id, company_id, 'Main'
  FROM stock_lots;

ALTER TABLE stock_lots ADD COLUMN location_id TEXT;

UPDATE stock_lots
   SET location_id = 'loc_main_' || company_id
 WHERE location_id IS NULL;

-- NOT NULL is enforced going forward via the route layer (new lots always
-- supply a location_id), not a table CHECK — SQLite's ALTER TABLE cannot add
-- a NOT NULL column without a default in one step once rows already exist,
-- and a default here would silently assign new lots to "Main" instead of
-- surfacing a missing location_id as the caller bug it would be.

CREATE INDEX IF NOT EXISTS stock_lots_location_fifo_idx
  ON stock_lots (company_id, product_id, location_id, received_at, id);
