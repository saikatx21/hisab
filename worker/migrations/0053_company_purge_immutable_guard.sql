-- Keep posted records immutable during normal operation, while allowing the
-- existing password/code-confirmed owner purge to remove one complete tenant.
-- The permit is inserted and consumed in the same atomic Worker D1 batch.
CREATE TABLE IF NOT EXISTS company_purge_permits (
  company_ref TEXT PRIMARY KEY NOT NULL
);

-- These tables already exist in production; include their deployed definitions
-- here as IF NOT EXISTS so a fresh D1 built from repository migrations has the
-- same tenant-owned immutable records and can install the same guards.
CREATE TABLE IF NOT EXISTS financial_year_locks (
  company_id   TEXT NOT NULL,
  fy           TEXT NOT NULL,
  period_start TEXT NOT NULL,
  period_end   TEXT NOT NULL,
  locked_at    TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  locked_by    INTEGER,
  reason       TEXT,
  PRIMARY KEY (company_id, fy),
  FOREIGN KEY (locked_by) REFERENCES auth_users(id)
);

CREATE TABLE IF NOT EXISTS auth_audit_events (
  id             INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id     TEXT NOT NULL,
  actor_user_id  INTEGER,
  action         TEXT NOT NULL,
  target_user_id INTEGER,
  before_json    TEXT,
  after_json     TEXT,
  created_at     TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (actor_user_id) REFERENCES auth_users(id),
  FOREIGN KEY (target_user_id) REFERENCES auth_users(id)
);

CREATE TABLE IF NOT EXISTS e_invoice_documents (
  id                     INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id             TEXT NOT NULL DEFAULT 'default',
  gstin_id               TEXT,
  source_type            TEXT NOT NULL,
  source_ref             TEXT NOT NULL,
  document_number        TEXT NOT NULL,
  document_date          TEXT NOT NULL,
  applicability_snapshot TEXT,
  canonical_request_hash TEXT,
  current_status         TEXT NOT NULL DEFAULT 'not_submitted',
  created_at             TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at             TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (length(trim(source_type)) > 0),
  CHECK (length(trim(source_ref)) > 0),
  CHECK (length(trim(document_number)) > 0),
  CHECK (length(trim(document_date)) > 0),
  UNIQUE (company_id, source_type, source_ref)
);

CREATE TABLE IF NOT EXISTS e_invoice_attempts (
  id                     INTEGER PRIMARY KEY AUTOINCREMENT,
  document_id            INTEGER NOT NULL REFERENCES e_invoice_documents(id) ON DELETE RESTRICT,
  attempt_no             INTEGER NOT NULL CHECK (attempt_no > 0),
  idempotency_key        TEXT NOT NULL,
  provider_code          TEXT,
  provider_schema_version TEXT,
  provider_request_id    TEXT,
  request_hash           TEXT,
  http_status            INTEGER CHECK (http_status IS NULL OR (http_status BETWEEN 100 AND 599)),
  provider_status_code   TEXT,
  provider_message       TEXT,
  irn                    TEXT,
  ack_number             TEXT,
  ack_date               TEXT,
  signed_qr_reference    TEXT,
  raw_response_reference TEXT,
  retryable              INTEGER NOT NULL DEFAULT 0 CHECK (retryable IN (0, 1)),
  created_at             TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (length(trim(idempotency_key)) > 0),
  UNIQUE (document_id, attempt_no)
);

CREATE TABLE IF NOT EXISTS e_invoice_events (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  document_id     INTEGER NOT NULL REFERENCES e_invoice_documents(id) ON DELETE RESTRICT,
  attempt_id      INTEGER REFERENCES e_invoice_attempts(id) ON DELETE RESTRICT,
  event_type      TEXT NOT NULL,
  status          TEXT,
  event_reference TEXT,
  details         TEXT,
  created_at      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (length(trim(event_type)) > 0)
);

DROP TRIGGER IF EXISTS vouchers_no_delete;
CREATE TRIGGER vouchers_no_delete
BEFORE DELETE ON vouchers
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'posted vouchers are immutable');
END;
CREATE TRIGGER IF NOT EXISTS vouchers_no_update
BEFORE UPDATE ON vouchers
BEGIN
  SELECT RAISE(ABORT, 'posted vouchers are immutable');
END;

DROP TRIGGER IF EXISTS voucher_lines_no_delete;
CREATE TRIGGER voucher_lines_no_delete
BEFORE DELETE ON voucher_lines
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'posted voucher lines are immutable');
END;
CREATE TRIGGER IF NOT EXISTS voucher_lines_no_update
BEFORE UPDATE ON voucher_lines
BEGIN
  SELECT RAISE(ABORT, 'posted voucher lines are immutable');
END;

DROP TRIGGER IF EXISTS financial_year_locks_no_delete;
CREATE TRIGGER financial_year_locks_no_delete
BEFORE DELETE ON financial_year_locks
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'financial year locks are immutable');
END;
CREATE TRIGGER IF NOT EXISTS financial_year_locks_no_update
BEFORE UPDATE ON financial_year_locks
BEGIN
  SELECT RAISE(ABORT, 'financial year locks are immutable');
END;

DROP TRIGGER IF EXISTS auth_audit_events_no_delete;
CREATE TRIGGER auth_audit_events_no_delete
BEFORE DELETE ON auth_audit_events
WHEN NOT EXISTS (
  SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id
)
BEGIN
  SELECT RAISE(ABORT, 'authentication audit events are immutable');
END;
CREATE TRIGGER IF NOT EXISTS auth_audit_events_no_update
BEFORE UPDATE ON auth_audit_events
BEGIN
  SELECT RAISE(ABORT, 'authentication audit events are immutable');
END;

DROP TRIGGER IF EXISTS e_invoice_attempts_no_delete;
CREATE TRIGGER e_invoice_attempts_no_delete
BEFORE DELETE ON e_invoice_attempts
WHEN NOT EXISTS (
  SELECT 1
    FROM company_purge_permits p
    JOIN e_invoice_documents d ON d.company_id = p.company_ref
   WHERE d.id = OLD.document_id
)
BEGIN
  SELECT RAISE(ABORT, 'e_invoice_attempts are append-only');
END;
CREATE TRIGGER IF NOT EXISTS e_invoice_attempts_append_only
BEFORE UPDATE ON e_invoice_attempts
BEGIN
  SELECT RAISE(ABORT, 'e_invoice_attempts are append-only');
END;

DROP TRIGGER IF EXISTS e_invoice_events_no_delete;
CREATE TRIGGER e_invoice_events_no_delete
BEFORE DELETE ON e_invoice_events
WHEN NOT EXISTS (
  SELECT 1
    FROM company_purge_permits p
    JOIN e_invoice_documents d ON d.company_id = p.company_ref
   WHERE d.id = OLD.document_id
)
BEGIN
  SELECT RAISE(ABORT, 'e_invoice_events are append-only');
END;
CREATE TRIGGER IF NOT EXISTS e_invoice_events_append_only
BEFORE UPDATE ON e_invoice_events
BEGIN
  SELECT RAISE(ABORT, 'e_invoice_events are append-only');
END;
