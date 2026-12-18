-- Persist only bounded completeness evidence; raw sale payloads remain in the client.
CREATE TABLE IF NOT EXISTS offline_sale_verification_checkpoints (
  company_id TEXT NOT NULL,
  device_id TEXT NOT NULL CHECK(length(device_id) = 64),
  business_date TEXT NOT NULL,
  cutoff_kind TEXT NOT NULL CHECK(cutoff_kind IN ('16:00', '00:00')),
  sale_count INTEGER NOT NULL CHECK(sale_count >= 0),
  first_sequence INTEGER,
  last_sequence INTEGER,
  ordered_digest TEXT NOT NULL CHECK(length(ordered_digest) = 64),
  created_at TEXT NOT NULL DEFAULT (datetime('now')),
  PRIMARY KEY (company_id, device_id, business_date, cutoff_kind),
  CHECK(
    (sale_count = 0 AND first_sequence IS NULL AND last_sequence IS NULL)
    OR
    (sale_count > 0 AND first_sequence > 0 AND last_sequence >= first_sequence
      AND last_sequence - first_sequence + 1 = sale_count)
  )
);

CREATE TRIGGER IF NOT EXISTS offline_sale_verification_checkpoints_no_update
BEFORE UPDATE ON offline_sale_verification_checkpoints
BEGIN
  SELECT RAISE(ABORT, 'offline verification checkpoints are immutable');
END;

CREATE TRIGGER IF NOT EXISTS offline_sale_verification_checkpoints_no_delete
BEFORE DELETE ON offline_sale_verification_checkpoints
BEGIN
  SELECT RAISE(ABORT, 'offline verification checkpoints are immutable');
END;
