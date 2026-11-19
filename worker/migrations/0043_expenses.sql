-- F17: expense categories, expense transactions, and other income.
--
-- `accounts` (0002) has NO company_id — it is one global table keyed by
-- `code TEXT PRIMARY KEY`, shared across every company (each company's own
-- balance against a shared code comes from voucher_lines.company_id, not
-- from the account row itself). A user-named category like "Rent" cannot
-- reuse the same account code across two different companies, so every
-- auto-created category account is qualified with its company_id in the
-- code itself: exp:<company_id>:<slug>. This also means a category name is
-- effectively global-unique by construction (two companies' "Rent" get
-- different codes), which is exactly the isolation every other company-
-- scoped table in this schema already provides by a company_id column —
-- this table has no such column to lean on, so the code encodes it instead.
--
-- Mirrors party_groups (0023) for the "user-named, created on first use"
-- shape, and bank_accounts (0041) for the "master + transaction sub-ledger"
-- shape — expense_categories is the master, expense_transactions the ledger.
--
-- This migration posts NOTHING by itself. Creating a category INSERTs into
-- `accounts` (as a child of 5400 Operating Expenses) at RUNTIME via POST
-- /expense-categories, not here — the 5400 parent itself was already seeded
-- by 0039. Recording a transaction posts Dr category account / Cr Cash or
-- Bank via POST /expense-categories/:id/transactions, or the Other Income
-- mirror via POST /other-income.

CREATE TABLE IF NOT EXISTS expense_categories (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL DEFAULT 'default',
  name          TEXT    NOT NULL,
  -- The accounts.code this category posts against — a child of 5400,
  -- created in the same request that inserts this row (never created here;
  -- see the design note above for why the code is company-qualified).
  account_code  TEXT    NOT NULL UNIQUE REFERENCES accounts(code),
  is_active     INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_expense_categories_company_name
  ON expense_categories (company_id, name);

CREATE TABLE IF NOT EXISTS expense_transactions (
  id                   INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id           TEXT    NOT NULL DEFAULT 'default',
  expense_category_id  INTEGER NOT NULL REFERENCES expense_categories(id),
  amount_paise         INTEGER NOT NULL CHECK (amount_paise > 0),
  mode                 TEXT    NOT NULL CHECK (mode IN ('cash', 'bank')),
  txn_date             TEXT    NOT NULL,
  narration            TEXT    NOT NULL DEFAULT '',
  client_ref           TEXT    NOT NULL,
  voucher_ref          TEXT    NOT NULL,
  actor_id             TEXT,
  business_date        TEXT,
  created_at           TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_expense_txn_company_clientref
  ON expense_transactions (company_id, client_ref);

CREATE INDEX IF NOT EXISTS idx_expense_txn_category_date
  ON expense_transactions (company_id, expense_category_id, txn_date);

-- Other income has no user-named categories in this slice (Vyapar's
-- resource inventory showed one "Other Income" bucket, not a category tree
-- like expenses) — every row posts against the single shared 4200 account,
-- so no master table is needed here, only the transaction log.
CREATE TABLE IF NOT EXISTS other_income_transactions (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL DEFAULT 'default',
  amount_paise  INTEGER NOT NULL CHECK (amount_paise > 0),
  mode          TEXT    NOT NULL CHECK (mode IN ('cash', 'bank')),
  txn_date      TEXT    NOT NULL,
  narration     TEXT    NOT NULL DEFAULT '',
  client_ref    TEXT    NOT NULL,
  voucher_ref   TEXT    NOT NULL,
  actor_id      TEXT,
  business_date TEXT,
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_other_income_company_clientref
  ON other_income_transactions (company_id, client_ref);

CREATE INDEX IF NOT EXISTS idx_other_income_company_date
  ON other_income_transactions (company_id, txn_date);
