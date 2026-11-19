-- F18: bank accounts and their transaction sub-ledger.
--
-- Shaped exactly like parties (0019) + party_transactions (0020): a master
-- table plus a subsidiary ledger, each transaction linked to the balanced
-- voucher the ledger posts for it. A bank account is a sub-ledger of the
-- single control account 1010 ("Bank Account") — the same way a party is a
-- sub-ledger of 1100/2000 — so the trial balance's 1010 total always equals
-- the sum of every bank account's own running balance; adding a bank account
-- never requires a new top-level account code.
--
-- This migration posts NOTHING by itself. The journal entry is posted at
-- RUNTIME by POST /bank-accounts/:id/transactions, in the same D1 batch as
-- the row insert. It does NOT touch the forbidden draft migration 0006.
--
-- Design notes:
--   * company_id from day one, scoping every query, same as every other
--     Phase-6 table.
--   * ifsc is validated by the route (format only — no bank API lookup,
--     matching the project's "no external network call for a static
--     validator" boundary already used elsewhere).
--   * account_number is stored as given (string, may have leading zeros);
--     never parsed as a number.
--   * bank_transactions.kind is deposit|withdrawal. A deposit is money IN to
--     this bank account (from cash, or received directly); a withdrawal is
--     money OUT. counter_account lets a deposit/withdrawal cite where the
--     other side of the money came from/went to when it is not plain Cash —
--     e.g. a transfer between two of this company's own bank accounts, which
--     the route recognises as a special case (Dr one bank / Cr the other,
--     never touching Cash) rather than forcing every movement through Cash.
--   * client_ref is the idempotency key (unique per company).
--   * voucher_ref ties to the posted voucher (type bank_transaction).

CREATE TABLE IF NOT EXISTS bank_accounts (
  id             TEXT    PRIMARY KEY,
  company_id     TEXT    NOT NULL DEFAULT 'default',
  account_name   TEXT    NOT NULL,
  account_number TEXT    NOT NULL DEFAULT '',
  ifsc           TEXT    NOT NULL DEFAULT '',
  bank_name      TEXT    NOT NULL DEFAULT '',
  is_active      INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  created_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_bank_accounts_company_active
  ON bank_accounts (company_id, is_active, account_name);

CREATE TABLE IF NOT EXISTS bank_transactions (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id      TEXT    NOT NULL DEFAULT 'default',
  bank_account_id TEXT    NOT NULL REFERENCES bank_accounts(id),
  kind            TEXT    NOT NULL CHECK (kind IN ('deposit', 'withdrawal')),
  -- 'cash' settles against Cash in Hand; 'transfer' settles against another
  -- of this company's own bank accounts (counter_bank_account_id required).
  counterparty    TEXT    NOT NULL DEFAULT 'cash' CHECK (counterparty IN ('cash', 'transfer')),
  counter_bank_account_id TEXT REFERENCES bank_accounts(id),
  amount_paise    INTEGER NOT NULL CHECK (amount_paise > 0),
  txn_date        TEXT    NOT NULL,
  narration       TEXT    NOT NULL DEFAULT '',
  client_ref      TEXT    NOT NULL,
  voucher_ref     TEXT    NOT NULL,
  actor_id        TEXT,
  business_date   TEXT,
  created_at      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (counterparty <> 'transfer' OR counter_bank_account_id IS NOT NULL),
  CHECK (counter_bank_account_id IS NULL OR counter_bank_account_id <> bank_account_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_bank_txn_company_clientref
  ON bank_transactions (company_id, client_ref);

CREATE INDEX IF NOT EXISTS idx_bank_txn_account_date
  ON bank_transactions (company_id, bank_account_id, txn_date);
