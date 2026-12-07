-- Encrypted cheque instrument register; money is held in Cheques in Hand/Issued until cleared.
CREATE TABLE IF NOT EXISTS cheque_instruments (
  id TEXT PRIMARY KEY,
  company_id TEXT NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
  direction TEXT NOT NULL CHECK (direction IN ('received', 'issued')),
  source_type TEXT NOT NULL,
  source_ref TEXT NOT NULL,
  party_id INTEGER,
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  instrument_number_enc TEXT NOT NULL,
  instrument_last4 TEXT NOT NULL CHECK (length(instrument_last4) = 4 AND instrument_last4 NOT GLOB '*[^0-9]*'),
  bank_name TEXT NOT NULL DEFAULT '',
  instrument_date TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'cleared')),
  cleared_on TEXT,
  bank_account_id TEXT,
  actor_id TEXT,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, source_type, source_ref, direction)
 );

CREATE INDEX IF NOT EXISTS cheque_instruments_register_idx
  ON cheque_instruments (company_id, status, direction, instrument_date, id);

CREATE INDEX IF NOT EXISTS cheque_instruments_party_idx
  ON cheque_instruments (company_id, party_id, instrument_date);

CREATE TRIGGER IF NOT EXISTS cheque_instruments_clearance_state_insert
BEFORE INSERT ON cheque_instruments
WHEN (NEW.status = 'pending' AND (NEW.cleared_on IS NOT NULL OR NEW.bank_account_id IS NOT NULL))
  OR (NEW.status = 'cleared' AND (NEW.cleared_on IS NULL OR NEW.bank_account_id IS NULL))
BEGIN
  SELECT RAISE(ABORT, 'cheque clearance fields do not match status');
END;

CREATE TRIGGER IF NOT EXISTS cheque_instruments_clearance_transition
BEFORE UPDATE ON cheque_instruments
WHEN OLD.status <> 'pending' OR NEW.status <> 'cleared'
  OR NEW.cleared_on IS NULL OR NEW.bank_account_id IS NULL
  OR NEW.id <> OLD.id OR NEW.company_id <> OLD.company_id
  OR NEW.direction <> OLD.direction OR NEW.source_type <> OLD.source_type
  OR NEW.source_ref <> OLD.source_ref OR NEW.party_id IS NOT OLD.party_id
  OR NEW.amount_paise <> OLD.amount_paise
  OR NEW.instrument_number_enc <> OLD.instrument_number_enc
  OR NEW.instrument_last4 <> OLD.instrument_last4 OR NEW.bank_name <> OLD.bank_name
  OR NEW.instrument_date <> OLD.instrument_date OR NEW.created_at <> OLD.created_at
  OR NEW.actor_id IS NOT OLD.actor_id
BEGIN
  SELECT RAISE(ABORT, 'cheque instruments are immutable except for one-time clearing');
END;
