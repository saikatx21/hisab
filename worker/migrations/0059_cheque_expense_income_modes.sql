-- Allow cheque settlements in expense and other-income transactions.
-- Rebuild both tables so historical rows remain unchanged while checks accept
-- the ledger-backed cheque mode added in the Worker.
CREATE TABLE expense_transactions_new (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL DEFAULT 'default',
  expense_category_id INTEGER NOT NULL REFERENCES expense_categories(id),
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  mode TEXT NOT NULL CHECK (mode IN ('cash', 'bank', 'cheque')),
  txn_date TEXT NOT NULL,
  narration TEXT NOT NULL DEFAULT '',
  client_ref TEXT NOT NULL,
  voucher_ref TEXT NOT NULL,
  actor_id TEXT,
  business_date TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO expense_transactions_new
  (id, company_id, expense_category_id, amount_paise, mode, txn_date, narration, client_ref, voucher_ref, actor_id, business_date, created_at)
SELECT id, company_id, expense_category_id, amount_paise, mode, txn_date, narration, client_ref, voucher_ref, actor_id, business_date, created_at
FROM expense_transactions;
DROP TABLE expense_transactions;
ALTER TABLE expense_transactions_new RENAME TO expense_transactions;
CREATE UNIQUE INDEX idx_expense_txn_company_clientref
  ON expense_transactions (company_id, client_ref);
CREATE INDEX idx_expense_txn_category_date
  ON expense_transactions (company_id, expense_category_id, txn_date);

CREATE TABLE other_income_transactions_new (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL DEFAULT 'default',
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  mode TEXT NOT NULL CHECK (mode IN ('cash', 'bank', 'cheque')),
  txn_date TEXT NOT NULL,
  narration TEXT NOT NULL DEFAULT '',
  client_ref TEXT NOT NULL,
  voucher_ref TEXT NOT NULL,
  actor_id TEXT,
  business_date TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO other_income_transactions_new
  (id, company_id, amount_paise, mode, txn_date, narration, client_ref, voucher_ref, actor_id, business_date, created_at)
SELECT id, company_id, amount_paise, mode, txn_date, narration, client_ref, voucher_ref, actor_id, business_date, created_at
FROM other_income_transactions;
DROP TABLE other_income_transactions;
ALTER TABLE other_income_transactions_new RENAME TO other_income_transactions;
CREATE UNIQUE INDEX idx_other_income_company_clientref
  ON other_income_transactions (company_id, client_ref);
CREATE INDEX idx_other_income_company_date
  ON other_income_transactions (company_id, txn_date);
