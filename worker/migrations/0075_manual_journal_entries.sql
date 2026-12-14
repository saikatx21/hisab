-- Manual adjustment journals: immutable, company-scoped headers with a
-- financial-year sequence. Voucher lines remain in the shared double-entry
-- ledger and are written in the same D1 batch as the header and sequence.
CREATE TABLE manual_journal_sequences (
  company_id TEXT NOT NULL,
  financial_year TEXT NOT NULL,
  last_number INTEGER NOT NULL CHECK (last_number > 0),
  PRIMARY KEY (company_id, financial_year)
);

CREATE TABLE manual_journal_entries (
  id TEXT PRIMARY KEY NOT NULL,
  company_id TEXT NOT NULL,
  client_ref TEXT NOT NULL,
  financial_year TEXT NOT NULL,
  serial_number INTEGER NOT NULL CHECK (serial_number > 0),
  entry_number TEXT NOT NULL,
  entry_date TEXT NOT NULL,
  narration TEXT NOT NULL,
  request_fingerprint TEXT NOT NULL,
  actor_user_id TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, client_ref),
  UNIQUE (company_id, financial_year, serial_number),
  UNIQUE (company_id, entry_number),
  CHECK (length(trim(client_ref)) BETWEEN 1 AND 128),
  CHECK (length(trim(narration)) BETWEEN 1 AND 500)
);

CREATE INDEX manual_journal_entries_company_date_idx
  ON manual_journal_entries (company_id, entry_date DESC, serial_number DESC);

CREATE TRIGGER manual_journal_entries_no_update
BEFORE UPDATE ON manual_journal_entries
BEGIN
  SELECT RAISE(ABORT, 'manual journal entries are immutable');
END;

CREATE TRIGGER manual_journal_entries_no_delete
BEFORE DELETE ON manual_journal_entries
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'manual journal entries are immutable');
END;
