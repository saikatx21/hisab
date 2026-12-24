-- Persist multi-mode settlement breakdowns for party receipts and payments.
-- Existing transactions remain single-mode and keep their original amount/mode.
ALTER TABLE party_transactions
  ADD COLUMN settlement_kind TEXT NOT NULL DEFAULT 'single'
  CHECK (settlement_kind IN ('single', 'split'));

CREATE TABLE party_transaction_settlements (
  company_id TEXT NOT NULL,
  client_ref TEXT NOT NULL,
  mode TEXT NOT NULL CHECK (mode IN ('cash', 'bank', 'upi', 'card', 'cheque')),
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (company_id, client_ref, mode),
  FOREIGN KEY (company_id, client_ref)
    REFERENCES party_transactions(company_id, client_ref) ON DELETE CASCADE
);

CREATE INDEX party_transaction_settlements_source_idx
  ON party_transaction_settlements(company_id, client_ref);

CREATE TRIGGER party_transaction_settlement_validate
BEFORE INSERT ON party_transaction_settlements
BEGIN
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1 FROM party_transactions t
    WHERE t.company_id = NEW.company_id AND t.client_ref = NEW.client_ref
      AND t.settlement_kind = 'split'
      AND t.amount_paise - t.discount_paise >= NEW.amount_paise + COALESCE((
        SELECT SUM(s.amount_paise) FROM party_transaction_settlements s
        WHERE s.company_id = NEW.company_id AND s.client_ref = NEW.client_ref
      ), 0)
  ) THEN RAISE(ABORT, 'settlement does not match a split party transaction') END;
END;

CREATE TRIGGER party_transaction_settlement_no_update
BEFORE UPDATE ON party_transaction_settlements
BEGIN
  SELECT RAISE(ABORT, 'party transaction settlements are immutable');
END;

CREATE TRIGGER party_transaction_settlement_no_delete
BEFORE DELETE ON party_transaction_settlements
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'party transaction settlements are immutable');
END;
