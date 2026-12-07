-- Allow party receipts and payments to settle through Cheques in Hand/Issued.
-- Rebuild the transaction table so existing history is preserved unchanged.
CREATE TABLE party_transactions_new (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL DEFAULT 'default',
  party_id      INTEGER NOT NULL REFERENCES parties(id),
  kind          TEXT    NOT NULL CHECK (kind IN ('receipt', 'payment')),
  mode          TEXT    NOT NULL CHECK (mode IN ('cash', 'bank', 'upi', 'card', 'cheque')),
  amount_paise  INTEGER NOT NULL CHECK (amount_paise > 0),
  txn_date      TEXT    NOT NULL,
  narration     TEXT    NOT NULL DEFAULT '',
  client_ref    TEXT    NOT NULL,
  voucher_ref   TEXT    NOT NULL,
  actor_id      TEXT,
  business_date TEXT,
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO party_transactions_new
  (id, company_id, party_id, kind, mode, amount_paise, txn_date, narration,
   client_ref, voucher_ref, actor_id, business_date, created_at)
SELECT id, company_id, party_id, kind, mode, amount_paise, txn_date, narration,
       client_ref, voucher_ref, actor_id, business_date, created_at
  FROM party_transactions;

DROP TABLE party_transactions;
ALTER TABLE party_transactions_new RENAME TO party_transactions;
CREATE UNIQUE INDEX idx_party_txn_company_clientref
  ON party_transactions (company_id, client_ref);
CREATE INDEX idx_party_txn_party_date
  ON party_transactions (company_id, party_id, txn_date);
