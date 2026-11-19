-- F21: fixed assets register + straight-line depreciation (Companies Act
-- Schedule II useful-life rates — user decision, see feature-parity-log.md).
--
-- Mirrors loan_accounts (0042): one master row per asset, posted once at
-- purchase; depreciation itself is a separate explicit action (never
-- automatic), posted via POST /fixed-assets/:id/depreciate for one period,
-- same "explicit confirmation over inferred automation" rule the rest of
-- this schema already follows (stock adjustments, EMI payments).
--
-- This migration posts NOTHING by itself. Purchase posts Dr Fixed Assets /
-- Cr Cash or Bank at RUNTIME; each depreciation run posts Dr Depreciation
-- Expense / Cr Accumulated Depreciation for that one asset, one period.
--
-- Design notes:
--   * company_id from day one.
--   * useful_life_years: Schedule II rate, picked by category at creation
--     time by the route (fixed table in assets.js, not user-entered — same
--     "no copied/hardcoded TAX constant" spirit extended to depreciation
--     rates: the TABLE is a named, reviewable constant, never a magic number
--     inline in posting code).
--   * cost_paise and useful_life_years are immutable once purchased — same
--     reasoning as a loan's principal/rate/tenure.
--   * accumulated_depreciation_paise is a running total the route maintains
--     (not recomputed from the transaction log), same convention as a loan's
--     outstanding_principal_paise.
--   * salvage value is NOT modeled: Schedule II already prescribes it as a
--     fixed 5% floor in most cases, and this slice has no asset-disposal
--     workflow yet to make a non-zero salvage value matter. depreciable_paise
--     generated column handles the 95% floor so it isn't recomputed in JS
--     on every posting.

CREATE TABLE IF NOT EXISTS fixed_assets (
  id                              TEXT    PRIMARY KEY,
  company_id                      TEXT    NOT NULL DEFAULT 'default',
  asset_name                      TEXT    NOT NULL,
  category                        TEXT    NOT NULL,
  cost_paise                      INTEGER NOT NULL CHECK (cost_paise > 0),
  useful_life_years               INTEGER NOT NULL CHECK (useful_life_years > 0),
  purchased_on                    TEXT    NOT NULL,
  -- Schedule II's 95%-of-cost depreciable base (5% residual value floor).
  depreciable_paise                INTEGER GENERATED ALWAYS AS (cost_paise * 95 / 100) STORED,
  accumulated_depreciation_paise   INTEGER NOT NULL DEFAULT 0 CHECK (accumulated_depreciation_paise >= 0),
  is_active                       INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  client_ref                      TEXT    NOT NULL,
  voucher_ref                     TEXT    NOT NULL,
  created_at                      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (accumulated_depreciation_paise <= depreciable_paise)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_fixed_assets_company_clientref
  ON fixed_assets (company_id, client_ref);

CREATE INDEX IF NOT EXISTS idx_fixed_assets_company_active
  ON fixed_assets (company_id, is_active, asset_name);

-- One row per depreciation run, so a period can never be posted twice for
-- the same asset (idempotent on client_ref, same as every other ledger-
-- posting table here) and the depreciation schedule is auditable.
CREATE TABLE IF NOT EXISTS fixed_asset_depreciations (
  id                INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id        TEXT    NOT NULL DEFAULT 'default',
  fixed_asset_id     TEXT    NOT NULL REFERENCES fixed_assets(id),
  amount_paise       INTEGER NOT NULL CHECK (amount_paise > 0),
  period_start       TEXT    NOT NULL,
  period_end         TEXT    NOT NULL,
  client_ref         TEXT    NOT NULL,
  voucher_ref        TEXT    NOT NULL,
  created_at         TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_fixed_asset_dep_company_clientref
  ON fixed_asset_depreciations (company_id, client_ref);

-- An asset cannot be depreciated twice for the SAME period (distinct from
-- client_ref dedup: a different client_ref covering a period already
-- closed must still be refused, which the route checks against this index
-- rather than the idempotency table).
CREATE UNIQUE INDEX IF NOT EXISTS idx_fixed_asset_dep_asset_period
  ON fixed_asset_depreciations (fixed_asset_id, period_start, period_end);
