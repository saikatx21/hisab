-- Phase 4: provider-neutral e-invoice evidence.
--
-- These tables describe evidence for an already-posted source document. They
-- do not decide applicability, create an IRN, call a provider, or post a
-- journal entry. Provider payloads and raw responses stay outside this schema;
-- only approved references and redacted operator evidence may be stored here.

CREATE TABLE IF NOT EXISTS e_invoice_documents (
  id                     INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id             TEXT    NOT NULL DEFAULT 'default',
  gstin_id               TEXT,
  source_type            TEXT    NOT NULL,
  source_ref             TEXT    NOT NULL,
  document_number        TEXT    NOT NULL,
  document_date          TEXT    NOT NULL,
  applicability_snapshot TEXT,
  canonical_request_hash TEXT,
  current_status         TEXT    NOT NULL DEFAULT 'not_submitted',
  created_at             TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at             TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (length(trim(source_type)) > 0),
  CHECK (length(trim(source_ref)) > 0),
  CHECK (length(trim(document_number)) > 0),
  CHECK (length(trim(document_date)) > 0),
  UNIQUE (company_id, source_type, source_ref)
);

CREATE INDEX IF NOT EXISTS e_invoice_documents_company_date_idx
  ON e_invoice_documents (company_id, document_date DESC, id DESC);

CREATE INDEX IF NOT EXISTS e_invoice_documents_company_status_idx
  ON e_invoice_documents (company_id, current_status, document_date DESC);

CREATE TABLE IF NOT EXISTS e_invoice_attempts (
  id                    INTEGER PRIMARY KEY AUTOINCREMENT,
  document_id           INTEGER NOT NULL REFERENCES e_invoice_documents(id) ON DELETE RESTRICT,
  attempt_no            INTEGER NOT NULL CHECK (attempt_no > 0),
  idempotency_key       TEXT    NOT NULL,
  provider_code         TEXT,
  provider_schema_version TEXT,
  provider_request_id   TEXT,
  request_hash          TEXT,
  http_status           INTEGER CHECK (http_status IS NULL OR (http_status BETWEEN 100 AND 599)),
  provider_status_code  TEXT,
  provider_message      TEXT,
  irn                   TEXT,
  ack_number            TEXT,
  ack_date              TEXT,
  signed_qr_reference   TEXT,
  raw_response_reference TEXT,
  retryable             INTEGER NOT NULL DEFAULT 0 CHECK (retryable IN (0, 1)),
  created_at            TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (length(trim(idempotency_key)) > 0),
  UNIQUE (document_id, attempt_no)
);

CREATE INDEX IF NOT EXISTS e_invoice_attempts_document_idx
  ON e_invoice_attempts (document_id, attempt_no DESC);

CREATE UNIQUE INDEX IF NOT EXISTS e_invoice_attempts_irn_idx
  ON e_invoice_attempts (irn) WHERE irn IS NOT NULL;

CREATE TABLE IF NOT EXISTS e_invoice_events (
  id             INTEGER PRIMARY KEY AUTOINCREMENT,
  document_id    INTEGER NOT NULL REFERENCES e_invoice_documents(id) ON DELETE RESTRICT,
  attempt_id     INTEGER REFERENCES e_invoice_attempts(id) ON DELETE RESTRICT,
  event_type     TEXT    NOT NULL,
  status         TEXT,
  event_reference TEXT,
  details        TEXT,
  created_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (length(trim(event_type)) > 0)
);

CREATE INDEX IF NOT EXISTS e_invoice_events_document_idx
  ON e_invoice_events (document_id, created_at DESC, id DESC);

-- Accepted provider responses and event history are evidence, not mutable
-- state. A later attempt/event represents a correction or transition.
CREATE TRIGGER IF NOT EXISTS e_invoice_attempts_append_only
BEFORE UPDATE ON e_invoice_attempts
BEGIN
  SELECT RAISE(ABORT, 'e_invoice_attempts are append-only');
END;

CREATE TRIGGER IF NOT EXISTS e_invoice_attempts_no_delete
BEFORE DELETE ON e_invoice_attempts
BEGIN
  SELECT RAISE(ABORT, 'e_invoice_attempts are append-only');
END;

CREATE TRIGGER IF NOT EXISTS e_invoice_events_append_only
BEFORE UPDATE ON e_invoice_events
BEGIN
  SELECT RAISE(ABORT, 'e_invoice_events are append-only');
END;

CREATE TRIGGER IF NOT EXISTS e_invoice_events_no_delete
BEFORE DELETE ON e_invoice_events
BEGIN
  SELECT RAISE(ABORT, 'e_invoice_events are append-only');
END;
