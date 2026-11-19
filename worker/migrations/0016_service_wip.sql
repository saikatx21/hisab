-- Phase 3 Step 2: point-in-time service WIP at cost.
--
-- Additive only. This migration stores WIP evidence and creates no vouchers.
-- The posting route accepts an explicit CTC-based costing rate and an explicit
-- attributable-overhead amount; it never derives cost from a billing rate.
--
-- WIP is only permitted for an APPROVED POINT_IN_TIME engagement. Over-time
-- engagements use the future contract-asset/revenue-recognition path instead.

CREATE TABLE IF NOT EXISTS service_wip_entries (
  client_ref             TEXT PRIMARY KEY,
  company_id             TEXT NOT NULL DEFAULT 'default',
  project_id             INTEGER NOT NULL REFERENCES projects(id),
  engagement_type_code   TEXT NOT NULL,
  period_end             TEXT NOT NULL,
  minutes                INTEGER NOT NULL CHECK (minutes > 0),
  costing_rate_paise     INTEGER NOT NULL CHECK (costing_rate_paise >= 0),
  direct_cost_paise      INTEGER NOT NULL CHECK (direct_cost_paise >= 0),
  overhead_paise         INTEGER NOT NULL CHECK (overhead_paise >= 0),
  total_paise            INTEGER NOT NULL CHECK (total_paise > 0),
  costing_basis          TEXT NOT NULL,
  overhead_basis         TEXT NOT NULL DEFAULT '',
  status                 TEXT NOT NULL DEFAULT 'OPEN'
                         CHECK (status IN ('OPEN', 'RELEASED')),
  invoice_ref            TEXT,
  release_ref            TEXT,
  actor_id               TEXT,
  business_date          TEXT,
  narration              TEXT NOT NULL DEFAULT '',
  request_fingerprint    TEXT,
  voucher_id             INTEGER REFERENCES vouchers(id),
  release_voucher_id     INTEGER REFERENCES vouchers(id),
  released_at            TEXT,
  created_at             TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS service_wip_company_project_idx
  ON service_wip_entries (company_id, project_id, period_end);
CREATE INDEX IF NOT EXISTS service_wip_company_status_idx
  ON service_wip_entries (company_id, status);
CREATE UNIQUE INDEX IF NOT EXISTS service_wip_release_ref_idx
  ON service_wip_entries (company_id, release_ref) WHERE release_ref IS NOT NULL;

CREATE TABLE IF NOT EXISTS service_wip_releases (
  release_ref  TEXT PRIMARY KEY,
  company_id   TEXT NOT NULL DEFAULT 'default',
  wip_ref      TEXT NOT NULL REFERENCES service_wip_entries(client_ref),
  invoice_ref  TEXT NOT NULL REFERENCES service_invoices(client_ref),
  release_date TEXT NOT NULL,
  actor_id     TEXT,
  business_date TEXT,
  voucher_id   INTEGER REFERENCES vouchers(id),
  created_at   TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, wip_ref)
);

CREATE INDEX IF NOT EXISTS service_wip_releases_company_invoice_idx
  ON service_wip_releases (company_id, invoice_ref);

CREATE TABLE IF NOT EXISTS service_wip_timesheets (
  wip_ref      TEXT    NOT NULL REFERENCES service_wip_entries(client_ref),
  company_id   TEXT    NOT NULL DEFAULT 'default',
  timesheet_id INTEGER NOT NULL REFERENCES timesheets(id),
  PRIMARY KEY (wip_ref, timesheet_id),
  UNIQUE (company_id, timesheet_id)
);

CREATE INDEX IF NOT EXISTS service_wip_timesheets_company_idx
  ON service_wip_timesheets (company_id, timesheet_id);
