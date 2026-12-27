-- Immutable bank reconciliation adjustments. Each row mirrors one balanced
-- voucher and keeps the per-bank subledger equal to account 1010.
CREATE TABLE IF NOT EXISTS bank_reconciliation_adjustments (
  id TEXT PRIMARY KEY,
  company_id TEXT NOT NULL,
  bank_account_id TEXT NOT NULL REFERENCES bank_accounts(id),
  kind TEXT NOT NULL CHECK (kind IN ('bank_charge', 'interest_received', 'unidentified_receipt', 'unidentified_debit')),
  contra_account_code TEXT NOT NULL REFERENCES accounts(code),
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  txn_date TEXT NOT NULL,
  reason TEXT NOT NULL CHECK (length(trim(reason)) BETWEEN 1 AND 500),
  client_ref TEXT NOT NULL,
  actor_id TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE(company_id, client_ref)
);

CREATE INDEX IF NOT EXISTS bank_reconciliation_adjustments_account_date_idx
  ON bank_reconciliation_adjustments(company_id, bank_account_id, txn_date);

-- Physical cash counts do not have a separate subledger table. This immutable
-- source row keeps the count and its exact difference linked to the voucher.
CREATE TABLE IF NOT EXISTS cash_count_adjustments (
  id TEXT PRIMARY KEY,
  company_id TEXT NOT NULL,
  kind TEXT NOT NULL CHECK (kind IN ('shortage', 'excess')),
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  txn_date TEXT NOT NULL,
  reason TEXT NOT NULL CHECK (length(trim(reason)) BETWEEN 1 AND 500),
  client_ref TEXT NOT NULL,
  difference_account_code TEXT NOT NULL REFERENCES accounts(code),
  actor_id TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE(company_id, client_ref)
);

CREATE INDEX IF NOT EXISTS cash_count_adjustments_date_idx
  ON cash_count_adjustments(company_id, txn_date);
