-- Append-only record of successful same-company backup restore attempts.
CREATE TABLE IF NOT EXISTS company_restore_events (
  id TEXT PRIMARY KEY,
  company_id TEXT NOT NULL,
  actor TEXT NOT NULL,
  source_exported_at TEXT,
  restored_rows INTEGER NOT NULL CHECK (restored_rows >= 0),
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_company_restore_events_company_time
  ON company_restore_events(company_id, created_at DESC);

CREATE TRIGGER IF NOT EXISTS company_restore_events_no_update
BEFORE UPDATE ON company_restore_events
BEGIN
  SELECT RAISE(ABORT, 'company restore events are immutable');
END;

CREATE TRIGGER IF NOT EXISTS company_restore_events_no_delete
BEFORE DELETE ON company_restore_events
BEGIN
  SELECT RAISE(ABORT, 'company restore events are immutable');
END;
