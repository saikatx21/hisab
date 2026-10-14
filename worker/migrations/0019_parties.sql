-- Phase 6: party master (customers & suppliers).
--
-- Additive. Introduces the party master so later beta slices (party ledger,
-- statements, aging, reminders, bulk import) have a real customer/supplier
-- entity instead of free-text names on documents.
--
-- This migration posts NOTHING by itself: creating the table and seeding one
-- equity account changes no voucher and no balance. The opening-balance
-- journal is posted at RUNTIME by POST /parties through the ledger service,
-- not here.
--
-- Design notes:
--   * company_id is present from day one (default 'default', matching
--     auth_users/auth_sessions and the single-company deployment) so Phase-6
--     multi-company is not blocked.
--   * code is unique PER COMPANY (a human-facing short reference), not globally.
--   * party_type is a coarse customer|supplier CHECK. A party that is both is a
--     later refinement; the beta needs the common case first.
--   * Money is integer paise. The opening balance is stored as a NON-NEGATIVE
--     amount plus a direction (dr|cr|none), never a signed float. 'none' means
--     no opening balance and nothing is posted.
--   * opening_balance_as_on is the as-on date for the opening entry (the FY
--     start, typically). It is a plain ISO date; posting uses it as the voucher
--     date.
--   * Phase-3 actor_id/business_date seam columns are carried for audit
--     continuity, same as projects/timesheets.

CREATE TABLE IF NOT EXISTS parties (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL DEFAULT 'default',
  code          TEXT    NOT NULL,
  name          TEXT    NOT NULL,
  party_type    TEXT    NOT NULL
                CHECK (party_type IN ('customer', 'supplier')),
  gstin         TEXT,
  -- Contact / address. Free text, all optional; a party may be a walk-in with
  -- only a name.
  phone         TEXT,
  email         TEXT,
  billing_address TEXT,
  state_code    TEXT,
  -- Credit terms. NULL = not set. credit_limit_paise is a non-negative integer
  -- in paise; credit_days a non-negative whole number of days.
  credit_limit_paise INTEGER CHECK (credit_limit_paise IS NULL OR credit_limit_paise >= 0),
  credit_days   INTEGER CHECK (credit_days IS NULL OR credit_days >= 0),
  -- Opening balance. amount is non-negative paise; direction says which way it
  -- leans. 'none' with a zero amount means no opening entry was posted.
  opening_balance_paise INTEGER NOT NULL DEFAULT 0
                CHECK (opening_balance_paise >= 0),
  opening_balance_dir   TEXT    NOT NULL DEFAULT 'none'
                CHECK (opening_balance_dir IN ('dr', 'cr', 'none')),
  opening_balance_as_on TEXT,
  is_active     INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  actor_id      TEXT,
  business_date TEXT,
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  -- A 'none' direction must carry a zero amount, and a dr/cr direction a
  -- positive amount. This keeps the stored opening balance internally
  -- consistent regardless of how a row is written. Table-level constraint, so
  -- it is placed after all column definitions.
  CHECK (
    (opening_balance_dir = 'none' AND opening_balance_paise = 0) OR
    (opening_balance_dir IN ('dr', 'cr') AND opening_balance_paise > 0)
  )
);

-- Party code is unique within a company (not across the whole deployment).
CREATE UNIQUE INDEX IF NOT EXISTS idx_parties_company_code
  ON parties (company_id, code);

-- Listing is usually filtered by type (customers vs suppliers).
CREATE INDEX IF NOT EXISTS idx_parties_company_type
  ON parties (company_id, party_type);

-- Opening Balance Equity: the equity suspense that party opening balances post
-- against. It nets against Capital once all opening balances are entered. The
-- ledger service references this by code (see src/ledger.js ACC map); the
-- migration only seeds it so the account exists before any posting.
INSERT OR IGNORE INTO accounts (code, name, type) VALUES
  ('3200', 'Opening Balance Equity', 'equity');
