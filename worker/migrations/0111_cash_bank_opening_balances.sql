-- Immutable, one-time opening balances for company cash and each bank account.
-- Amounts and dates are also posted in balanced vouchers by the Worker route.

CREATE TABLE IF NOT EXISTS cash_opening_balances (
  company_id TEXT PRIMARY KEY,
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  txn_date TEXT NOT NULL,
  client_ref TEXT NOT NULL,
  actor_id TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, client_ref)
);

CREATE TABLE IF NOT EXISTS bank_opening_balances (
  id TEXT PRIMARY KEY,
  company_id TEXT NOT NULL,
  bank_account_id TEXT NOT NULL REFERENCES bank_accounts(id),
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  txn_date TEXT NOT NULL,
  client_ref TEXT NOT NULL,
  actor_id TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, bank_account_id),
  UNIQUE (company_id, client_ref)
);

CREATE INDEX IF NOT EXISTS bank_opening_balances_date_idx
  ON bank_opening_balances(company_id, txn_date);

-- Keep the no-prior-activity rule at the database write boundary too. The
-- Worker checks first for a clear response; these triggers close the race if
-- another posting lands before the opening source INSERT in the D1 batch.
CREATE TRIGGER IF NOT EXISTS cash_opening_requires_empty_ledger
BEFORE INSERT ON cash_opening_balances
WHEN EXISTS (
  SELECT 1 FROM vouchers v
  JOIN voucher_lines vl ON vl.voucher_id = v.id
  WHERE v.company_id = NEW.company_id AND vl.account_code = '1000'
)
BEGIN
  SELECT RAISE(ABORT, 'cash opening balance requires an empty cash ledger');
END;

CREATE TRIGGER IF NOT EXISTS bank_opening_requires_empty_subledger
BEFORE INSERT ON bank_opening_balances
WHEN EXISTS (
  SELECT 1 FROM bank_transactions
   WHERE company_id = NEW.company_id AND bank_account_id = NEW.bank_account_id
)
OR EXISTS (
  SELECT 1 FROM bank_reconciliation_adjustments
   WHERE company_id = NEW.company_id AND bank_account_id = NEW.bank_account_id
)
OR EXISTS (
  SELECT 1 FROM sale_payments
   WHERE company_id = NEW.company_id AND bank_account_id = NEW.bank_account_id
)
OR EXISTS (
  SELECT 1 FROM cheque_instruments
   WHERE company_id = NEW.company_id AND bank_account_id = NEW.bank_account_id AND status = 'cleared'
)
BEGIN
  SELECT RAISE(ABORT, 'bank opening balance requires an empty bank subledger');
END;
