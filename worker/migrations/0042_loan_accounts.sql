-- F20: loan accounts and their EMI/transaction sub-ledger.
--
-- Shaped like bank_accounts (0041): a master table plus a subsidiary ledger.
-- A loan account is a sub-ledger of the single control account 2200 (Loans
-- Payable), same reasoning as bank accounts under 1010 — the trial balance's
-- 2200 total always equals the sum of every loan's own outstanding principal.
--
-- Interest method is reducing-balance, computed monthly (user decision,
-- recorded in docs/feature-parity-log.md F20). The EMI amount and schedule
-- are computed by pure functions in loans.js, NOT stored as a precomputed
-- table — recomputing from principal/rate/tenure is cheap, deterministic,
-- and never drifts from what was actually posted, unlike a stored schedule
-- that a later rate correction could silently disagree with.
--
-- This migration posts NOTHING by itself. Taking the loan posts
-- Dr Cash/Bank / Cr Loans Payable at RUNTIME via POST /loan-accounts; each
-- EMI payment posts Dr Loans Payable (principal) + Dr Interest Expense
-- (interest) / Cr Cash/Bank via POST /loan-accounts/:id/payments, in the
-- same D1 batch as the row insert.
--
-- Design notes:
--   * company_id from day one, scoping every query.
--   * principal_paise, annual_rate_bps, tenure_months are immutable once the
--     loan is taken — exactly like a party's opening balance fields, because
--     changing them after disbursement would silently rewrite history that
--     EMI payments already posted against.
--   * outstanding_principal_paise is a running total the route maintains on
--     every payment — not recomputed from the transaction log on every read,
--     so a loan statement query stays a single row lookup.
--   * started_on is the disbursement date; the first EMI's interest accrues
--     from this date, not from account creation (there is no such gap: the
--     disbursement voucher is posted in the same request that creates the row).

CREATE TABLE IF NOT EXISTS loan_accounts (
  id                        TEXT    PRIMARY KEY,
  company_id                TEXT    NOT NULL DEFAULT 'default',
  lender_name                TEXT    NOT NULL,
  principal_paise            INTEGER NOT NULL CHECK (principal_paise > 0),
  -- Basis points per annum (1800 = 18%/yr), matching the GST rate convention
  -- elsewhere — never a float percentage.
  annual_rate_bps             INTEGER NOT NULL CHECK (annual_rate_bps >= 0),
  tenure_months               INTEGER NOT NULL CHECK (tenure_months > 0),
  started_on                  TEXT    NOT NULL,
  outstanding_principal_paise INTEGER NOT NULL CHECK (outstanding_principal_paise >= 0),
  is_active                   INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  client_ref                  TEXT    NOT NULL,
  voucher_ref                 TEXT    NOT NULL,
  created_at                  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_loan_accounts_company_clientref
  ON loan_accounts (company_id, client_ref);

CREATE INDEX IF NOT EXISTS idx_loan_accounts_company_active
  ON loan_accounts (company_id, is_active, lender_name);

CREATE TABLE IF NOT EXISTS loan_transactions (
  id                INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id        TEXT    NOT NULL DEFAULT 'default',
  loan_account_id    TEXT    NOT NULL REFERENCES loan_accounts(id),
  -- principal_paise + interest_paise = amount_paise (an EMI payment), or
  -- interest_paise = 0 (an extra principal-only prepayment).
  amount_paise       INTEGER NOT NULL CHECK (amount_paise > 0),
  principal_paise    INTEGER NOT NULL CHECK (principal_paise >= 0),
  interest_paise     INTEGER NOT NULL CHECK (interest_paise >= 0),
  mode               TEXT    NOT NULL CHECK (mode IN ('cash', 'bank')),
  txn_date           TEXT    NOT NULL,
  narration          TEXT    NOT NULL DEFAULT '',
  client_ref         TEXT    NOT NULL,
  voucher_ref        TEXT    NOT NULL,
  actor_id           TEXT,
  business_date      TEXT,
  created_at         TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (principal_paise + interest_paise = amount_paise)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_loan_txn_company_clientref
  ON loan_transactions (company_id, client_ref);

CREATE INDEX IF NOT EXISTS idx_loan_txn_account_date
  ON loan_transactions (company_id, loan_account_id, txn_date);
