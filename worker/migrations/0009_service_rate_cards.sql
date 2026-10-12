-- Phase 3: service master billing basis + date-effective rate card.
--
-- Additive and backward compatible. It does not edit an applied migration and
-- it does not touch the deferred 0006 identity/RBAC draft. No posting logic is
-- introduced here: a rate card is master data, not a journal entry. Service
-- billing (invoice, WIP, revenue recognition) is a later, separately approved
-- slice.
--
-- The service master is NOT a new table. A service already exists as a
-- `products` row with kind = 'service', carrying its SAC in tax_code, its GST
-- slab in gst_rate_bps and unit = 'NA'. Forking that into a parallel
-- service_items table would duplicate the catalog and break the single-catalog
-- hybrid invoice (goods + service lines on one bill). So this migration only
-- adds the genuinely new pieces: how a service is billed, and what it costs on
-- a given date.
--
-- MONEY IS INTEGER PAISE. Rates follow the same rule as every other amount.

-- ---------------------------------------------------------------------------
-- Billing basis on the item itself.
--
-- fixed     - one agreed fee for the engagement
-- hourly    - time & material: rate x hours
-- milestone - invoiced on completion of defined stages
-- retainer  - recurring (AMC / subscription)
--
-- NULL means "not a billed-by-basis service": every good and every legacy
-- service row keeps NULL, so existing rows are unchanged and nothing that reads
-- products has to handle a new non-null default. A service acquires a basis
-- only when an admin sets one.
-- ---------------------------------------------------------------------------
ALTER TABLE products ADD COLUMN billing_basis TEXT
  CHECK (billing_basis IS NULL OR billing_basis IN
         ('fixed', 'hourly', 'milestone', 'retainer'));

-- ---------------------------------------------------------------------------
-- Date-effective rate card.
--
-- A standard rate per service, optionally per client tier, valid over a date
-- window. The whole point is date-effectiveness (spec 8, AGENTS.md 5.1): a
-- document dated in June must use the rate that was valid in June even if the
-- rate was raised in August. resolveRate() in services.js picks the row whose
-- [effective_from, effective_to] window covers the document date.
--
-- product_id references a service item. The application layer enforces that the
-- product is kind = 'service' before inserting; SQLite cannot express that
-- cross-row CHECK, so it is validated in services.js / the route, not here.
--
-- client_tier NULL is the default tier used when a document names no tier.
-- effective_to NULL is an open-ended window (the current rate).
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS service_rate_cards (
  id             INTEGER PRIMARY KEY AUTOINCREMENT,
  -- The Worker/D1 binding is the current server-side company boundary; the
  -- client never supplies it. A later shared-database tenant design can replace
  -- this without changing the rate-card shape.
  company_id     TEXT    NOT NULL DEFAULT 'default',
  product_id     TEXT    NOT NULL REFERENCES products(id),
  -- NULL = the default tier. A named tier (e.g. 'retail', 'wholesale',
  -- 'dealer') overrides the default for that client class.
  client_tier    TEXT,
  rate_paise     INTEGER NOT NULL CHECK (rate_paise >= 0),
  -- What the rate is measured against. Must agree with the item's billing_basis
  -- at resolution time; validated in services.js.
  rate_unit      TEXT    NOT NULL
                 CHECK (rate_unit IN ('per_hour', 'per_project', 'per_period')),
  -- Inclusive calendar date (YYYY-MM-DD) the rate starts applying.
  effective_from TEXT    NOT NULL,
  -- Inclusive calendar date the rate stops applying; NULL = open-ended.
  effective_to   TEXT,
  is_active      INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  created_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  -- A window cannot end before it starts.
  CHECK (effective_to IS NULL OR effective_to >= effective_from)
);

-- Resolution reads by (company, product, tier) then filters by date window and
-- orders by effective_from DESC to take the latest window that still covers the
-- document date. This index serves that read.
CREATE INDEX IF NOT EXISTS service_rate_cards_lookup_idx
  ON service_rate_cards (company_id, product_id, client_tier, effective_from);

-- A new rate for a tier should supersede the old one by opening a new window,
-- not by colliding on a key. Two active open-ended windows for the same
-- (company, product, tier) would make resolution ambiguous, so forbid exactly
-- that: at most one active row per tier may have effective_to IS NULL.
CREATE UNIQUE INDEX IF NOT EXISTS service_rate_cards_open_window_idx
  ON service_rate_cards (company_id, product_id, client_tier)
  WHERE effective_to IS NULL AND is_active = 1;

-- Default-tier variant of the same guard: the partial index above does not
-- treat NULL client_tier rows as colliding (NULLs are distinct in a UNIQUE
-- index), so a separate guard covers the default tier explicitly.
CREATE UNIQUE INDEX IF NOT EXISTS service_rate_cards_open_default_idx
  ON service_rate_cards (company_id, product_id)
  WHERE client_tier IS NULL AND effective_to IS NULL AND is_active = 1;

-- Service billing basis for the two demo services seeded in 0002, so the engine
-- has a worked example out of the box. Delivery is a fixed fee; catering is
-- quoted per project.
UPDATE products SET billing_basis = 'fixed'
  WHERE id = 'delivery' AND kind = 'service' AND billing_basis IS NULL;
UPDATE products SET billing_basis = 'milestone'
  WHERE id = 'catering' AND kind = 'service' AND billing_basis IS NULL;
