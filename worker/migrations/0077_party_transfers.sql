-- Company-scoped transfer of an existing customer receivable or supplier
-- payable between parties. A transfer moves control-account attribution only;
-- it never moves cash, inventory, revenue, or tax.
CREATE TABLE party_transfers (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  from_party_id INTEGER NOT NULL REFERENCES parties(id),
  to_party_id INTEGER NOT NULL REFERENCES parties(id),
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  txn_date TEXT NOT NULL,
  narration TEXT NOT NULL DEFAULT '',
  client_ref TEXT NOT NULL,
  voucher_ref TEXT NOT NULL,
  actor_id TEXT,
  request_fingerprint TEXT NOT NULL,
  financial_year TEXT NOT NULL,
  serial_number INTEGER NOT NULL CHECK (serial_number > 0),
  transfer_number TEXT NOT NULL,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (from_party_id != to_party_id),
  CHECK (length(trim(client_ref)) BETWEEN 1 AND 128),
  CHECK (length(narration) <= 500),
  UNIQUE (company_id, client_ref),
  UNIQUE (company_id, financial_year, serial_number),
  UNIQUE (company_id, transfer_number)
);

CREATE TABLE party_transfer_sequences (
  company_id TEXT NOT NULL,
  financial_year TEXT NOT NULL,
  last_number INTEGER NOT NULL CHECK (last_number > 0),
  PRIMARY KEY (company_id, financial_year)
);

CREATE INDEX party_transfers_company_date_idx
  ON party_transfers (company_id, txn_date DESC, id DESC);

CREATE TRIGGER party_transfers_no_update
BEFORE UPDATE ON party_transfers
BEGIN
  SELECT RAISE(ABORT, 'party transfers are immutable');
END;

CREATE TRIGGER party_transfers_no_delete
BEFORE DELETE ON party_transfers
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'party transfers are immutable');
END;
