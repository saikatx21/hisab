-- Record loan disbursement mode and permit cheque repayments.
-- Historical disbursement modes are recovered from the original ledger voucher;
-- rows without a recoverable settlement line remain marked legacy.
ALTER TABLE loan_accounts
  ADD COLUMN disbursement_mode TEXT NOT NULL DEFAULT 'legacy'
  CHECK (disbursement_mode IN ('legacy', 'cash', 'bank', 'cheque'));

UPDATE loan_accounts
   SET disbursement_mode = COALESCE((
     SELECT CASE vl.account_code
       WHEN '1000' THEN 'cash'
       WHEN '1010' THEN 'bank'
       WHEN '1020' THEN 'cheque'
       ELSE 'legacy'
     END
       FROM vouchers v
       JOIN voucher_lines vl ON vl.voucher_id = v.id
      WHERE v.company_id = loan_accounts.company_id
        AND v.ref = loan_accounts.voucher_ref
        AND v.type = 'loan_disbursement'
        AND vl.debit_paise > 0
      ORDER BY vl.id
      LIMIT 1
   ), 'legacy');

CREATE TABLE loan_transactions_new (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL DEFAULT 'default',
  loan_account_id TEXT NOT NULL REFERENCES loan_accounts(id),
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  principal_paise INTEGER NOT NULL CHECK (principal_paise >= 0),
  interest_paise INTEGER NOT NULL CHECK (interest_paise >= 0),
  mode TEXT NOT NULL CHECK (mode IN ('cash', 'bank', 'cheque')),
  txn_date TEXT NOT NULL,
  narration TEXT NOT NULL DEFAULT '',
  client_ref TEXT NOT NULL,
  voucher_ref TEXT NOT NULL,
  actor_id TEXT,
  business_date TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (principal_paise + interest_paise = amount_paise)
);
INSERT INTO loan_transactions_new
  (id, company_id, loan_account_id, amount_paise, principal_paise, interest_paise, mode, txn_date, narration, client_ref, voucher_ref, actor_id, business_date, created_at)
SELECT id, company_id, loan_account_id, amount_paise, principal_paise, interest_paise, mode, txn_date, narration, client_ref, voucher_ref, actor_id, business_date, created_at
FROM loan_transactions;
DROP TABLE loan_transactions;
ALTER TABLE loan_transactions_new RENAME TO loan_transactions;
CREATE UNIQUE INDEX idx_loan_txn_company_clientref
  ON loan_transactions (company_id, client_ref);
CREATE INDEX idx_loan_txn_account_date
  ON loan_transactions (company_id, loan_account_id, txn_date);
