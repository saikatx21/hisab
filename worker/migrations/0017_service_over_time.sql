-- Phase 3 Step 5: hourly over-time revenue accrual and milestone invoices.
--
-- Additive only. This migration stores contract-asset evidence and adds no
-- vouchers. Posting is performed by the admin-only Worker routes through the
-- ledger builders. This first slice supports TM_HOURLY / RIGHT_TO_INVOICE;
-- input/output progress methods and AMC schedules remain separate work.
--
-- MONEY INTEGER PAISE. GST is recorded on milestone invoices, never on an
-- over-time revenue accrual.

ALTER TABLE projects ADD COLUMN engagement_type_code TEXT;

ALTER TABLE service_invoices ADD COLUMN project_id INTEGER REFERENCES projects(id);
ALTER TABLE service_invoices ADD COLUMN milestone_ref TEXT;
ALTER TABLE service_invoices ADD COLUMN contract_asset_applied_paise INTEGER NOT NULL DEFAULT 0
  CHECK (contract_asset_applied_paise >= 0);
ALTER TABLE service_invoices ADD COLUMN deferred_revenue_paise INTEGER NOT NULL DEFAULT 0
  CHECK (deferred_revenue_paise >= 0);
ALTER TABLE service_invoices ADD COLUMN request_fingerprint TEXT;

CREATE INDEX IF NOT EXISTS projects_company_engagement_idx
  ON projects (company_id, engagement_type_code);
CREATE INDEX IF NOT EXISTS service_invoices_company_project_idx
  ON service_invoices (company_id, project_id, invoice_date);
CREATE UNIQUE INDEX IF NOT EXISTS service_invoices_project_milestone_idx
  ON service_invoices (company_id, project_id, milestone_ref)
  WHERE project_id IS NOT NULL AND milestone_ref IS NOT NULL;

-- GST/SAC evidence for Step 5 invoices. The current product row is mutable, so
-- a historical invoice must resolve a date-effective rate from this table rather
-- than silently using today's catalog value. Onboarding must seed the rows.
CREATE TABLE IF NOT EXISTS service_gst_rate_history (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id      TEXT NOT NULL DEFAULT 'default',
  product_id      TEXT NOT NULL REFERENCES products(id),
  gst_rate_bps    INTEGER NOT NULL CHECK (gst_rate_bps >= 0),
  effective_from  TEXT NOT NULL,
  effective_to    TEXT,
  is_active       INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  created_at      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (effective_to IS NULL OR effective_to >= effective_from)
);

CREATE INDEX IF NOT EXISTS service_gst_rate_history_lookup_idx
  ON service_gst_rate_history (company_id, product_id, effective_from DESC);

CREATE UNIQUE INDEX IF NOT EXISTS service_gst_rate_history_open_idx
  ON service_gst_rate_history (company_id, product_id)
  WHERE effective_to IS NULL AND is_active = 1;

CREATE TRIGGER IF NOT EXISTS service_over_time_invoice_shape
BEFORE INSERT ON service_invoices
WHEN NEW.recognition_method = 'OVER_TIME_RIGHT_TO_INVOICE'
BEGIN
  SELECT CASE WHEN NEW.project_id IS NULL OR
    NEW.contract_asset_applied_paise + NEW.deferred_revenue_paise <> NEW.taxable_paise
  THEN RAISE(ABORT, 'over-time invoice allocation does not reconcile') END;
END;

-- One accrual is an immutable period-close evidence record. The two amount
-- columns reconcile the earned value to its destination at posting time:
-- deferred_released + contract_asset_created = earned.
CREATE TABLE IF NOT EXISTS service_revenue_accruals (
  accrual_ref                  TEXT PRIMARY KEY,
  company_id                   TEXT NOT NULL DEFAULT 'default',
  project_id                   INTEGER NOT NULL REFERENCES projects(id),
  engagement_type_code         TEXT NOT NULL,
  recognition_method           TEXT NOT NULL
                               CHECK (recognition_method = 'OVER_TIME_RIGHT_TO_INVOICE'),
  period_end                   TEXT NOT NULL,
  minutes                      INTEGER NOT NULL CHECK (minutes > 0),
  earned_paise                 INTEGER NOT NULL CHECK (earned_paise > 0),
  deferred_released_paise      INTEGER NOT NULL CHECK (deferred_released_paise >= 0),
  contract_asset_created_paise INTEGER NOT NULL CHECK (contract_asset_created_paise >= 0),
  request_fingerprint          TEXT NOT NULL,
  actor_id                     TEXT,
  business_date                TEXT,
  narration                    TEXT NOT NULL DEFAULT '',
  voucher_id                   INTEGER REFERENCES vouchers(id),
  created_at                   TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (deferred_released_paise + contract_asset_created_paise = earned_paise)
);

CREATE INDEX IF NOT EXISTS service_revenue_accruals_company_project_idx
  ON service_revenue_accruals (company_id, project_id, period_end);

-- Source snapshots make the posting reproducible even if a timesheet is later
-- edited by an administrative correction flow. The unique company/timesheet
-- index is the database-level duplicate-accrual guard.
CREATE TABLE IF NOT EXISTS service_revenue_accrual_timesheets (
  accrual_ref       TEXT NOT NULL REFERENCES service_revenue_accruals(accrual_ref),
  company_id        TEXT NOT NULL DEFAULT 'default',
  timesheet_id      INTEGER NOT NULL REFERENCES timesheets(id),
  minutes           INTEGER NOT NULL CHECK (minutes > 0),
  rate_paise        INTEGER NOT NULL CHECK (rate_paise > 0),
  earned_paise      INTEGER NOT NULL CHECK (earned_paise > 0),
  PRIMARY KEY (accrual_ref, timesheet_id),
  UNIQUE (company_id, timesheet_id)
);

CREATE INDEX IF NOT EXISTS service_revenue_accrual_timesheets_company_idx
  ON service_revenue_accrual_timesheets (company_id, timesheet_id);

-- Evidence for each contract-asset amount moved to Debtors by a milestone
-- invoice. A trigger protects the dynamic sum under concurrent postings.
CREATE TABLE IF NOT EXISTS service_invoice_contract_asset_allocations (
  invoice_ref       TEXT NOT NULL REFERENCES service_invoices(client_ref),
  company_id        TEXT NOT NULL DEFAULT 'default',
  project_id        INTEGER NOT NULL REFERENCES projects(id),
  accrual_ref       TEXT NOT NULL REFERENCES service_revenue_accruals(accrual_ref),
  amount_paise      INTEGER NOT NULL CHECK (amount_paise > 0),
  created_at        TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (invoice_ref, accrual_ref)
);

CREATE INDEX IF NOT EXISTS service_invoice_asset_allocations_company_project_idx
  ON service_invoice_contract_asset_allocations (company_id, project_id);

CREATE TRIGGER IF NOT EXISTS service_asset_allocation_limit
BEFORE INSERT ON service_invoice_contract_asset_allocations
BEGIN
  SELECT CASE WHEN
    (SELECT contract_asset_created_paise
       FROM service_revenue_accruals
      WHERE company_id = NEW.company_id AND accrual_ref = NEW.accrual_ref) IS NULL
    OR (SELECT COALESCE(SUM(amount_paise), 0)
       FROM service_invoice_contract_asset_allocations
      WHERE company_id = NEW.company_id AND accrual_ref = NEW.accrual_ref)
    + NEW.amount_paise >
    (SELECT contract_asset_created_paise
       FROM service_revenue_accruals
      WHERE company_id = NEW.company_id AND accrual_ref = NEW.accrual_ref)
  THEN RAISE(ABORT, 'contract asset allocation exceeds earned balance') END;
END;

-- Invoice-first ordering creates Deferred Revenue. Later period accruals release
-- that liability, and this table prevents releasing any invoice twice or beyond
-- its recorded deferred balance.
CREATE TABLE IF NOT EXISTS service_deferred_revenue_releases (
  release_ref        TEXT PRIMARY KEY,
  company_id         TEXT NOT NULL DEFAULT 'default',
  project_id         INTEGER NOT NULL REFERENCES projects(id),
  accrual_ref        TEXT NOT NULL REFERENCES service_revenue_accruals(accrual_ref),
  source_invoice_ref TEXT NOT NULL REFERENCES service_invoices(client_ref),
  amount_paise       INTEGER NOT NULL CHECK (amount_paise > 0),
  created_at         TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, accrual_ref, source_invoice_ref)
);

CREATE INDEX IF NOT EXISTS service_deferred_releases_company_project_idx
  ON service_deferred_revenue_releases (company_id, project_id);

CREATE TRIGGER IF NOT EXISTS service_deferred_release_limit
BEFORE INSERT ON service_deferred_revenue_releases
BEGIN
  SELECT CASE WHEN
    (SELECT deferred_revenue_paise
       FROM service_invoices
      WHERE company_id = NEW.company_id AND client_ref = NEW.source_invoice_ref) IS NULL
    OR (SELECT COALESCE(SUM(amount_paise), 0)
       FROM service_deferred_revenue_releases
      WHERE company_id = NEW.company_id AND source_invoice_ref = NEW.source_invoice_ref)
    + NEW.amount_paise >
    (SELECT deferred_revenue_paise
       FROM service_invoices
      WHERE company_id = NEW.company_id AND client_ref = NEW.source_invoice_ref)
  THEN RAISE(ABORT, 'deferred revenue release exceeds invoice balance') END;
END;
