-- Phase 3 Slice B: project + timesheet capture foundation.
--
-- Additive and backward compatible. It does not edit an applied migration and
-- it does not touch the deferred 0006 identity/RBAC draft. NO POSTING is
-- introduced here: a project and a timesheet row are captured data, not journal
-- entries. Service billing (invoice, WIP, unbilled-revenue and deferred-revenue
-- recognition under Ind AS 115, TDS-adjusted receipts) is a later, separately
-- approved slice with open CA questions recorded in
-- docs/phase3-service-foundation-scope.md.
--
-- The point of this slice is to capture the raw material a future billing slice
-- turns into invoices: projects, and the billable / non-billable time logged
-- against them. Capturing the data first lets the posting slice be designed
-- against real rows and reviewed on its own.
--
-- MONEY IS INTEGER PAISE. Time is INTEGER MINUTES. Never float for either.

-- ---------------------------------------------------------------------------
-- Projects / engagements.
--
-- A project is a unit of service work with a budget and a lifecycle. The client
-- (party) reference is a nullable text seam: the Phase 6 party module does not
-- exist yet, so a project may record a free-text client reference now and be
-- linked to a real party row later without a schema change.
--
-- cost_center is a nullable seam column for later cost-centre reporting
-- (AGENTS.md: include cost_center_id from day one so later phases are not
-- blocked). It is captured, not yet used by any posting.
--
-- actor_id / business_date mirror the 0005 audit/offline-date seam carried by
-- sales, purchases and credit notes.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS projects (
  id             INTEGER PRIMARY KEY AUTOINCREMENT,
  -- The Worker/D1 binding is the current server-side company boundary; the
  -- client never supplies it. A later shared-database tenant design can replace
  -- this without changing the project shape.
  company_id     TEXT    NOT NULL DEFAULT 'default',
  -- A short human code typed and shown at a counter; unique per company so a
  -- project can be referenced by code, not just numeric id.
  code           TEXT    NOT NULL,
  name           TEXT    NOT NULL,
  -- Nullable until the Phase 6 party module exists. Free-text client reference.
  client_ref     TEXT,
  -- Budgeted engagement value in paise. Nullable: not every engagement is
  -- budgeted up front. Zero is a valid budget; negative is not.
  budget_paise   INTEGER CHECK (budget_paise IS NULL OR budget_paise >= 0),
  start_date     TEXT,
  end_date       TEXT,
  status         TEXT    NOT NULL DEFAULT 'active'
                 CHECK (status IN ('active', 'on_hold', 'completed', 'cancelled')),
  -- Seam for later cost-centre reporting; captured, not yet posted.
  cost_center    TEXT,
  actor_id       TEXT,
  business_date  TEXT,
  created_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  -- A project window cannot end before it starts (when both are known).
  CHECK (end_date IS NULL OR start_date IS NULL OR end_date >= start_date)
);

-- A project code is unique within a company so it can be used as a stable
-- reference. Different companies may reuse the same code.
CREATE UNIQUE INDEX IF NOT EXISTS projects_company_code_idx
  ON projects (company_id, code);

CREATE INDEX IF NOT EXISTS projects_company_status_idx
  ON projects (company_id, status);

-- ---------------------------------------------------------------------------
-- Timesheets.
--
-- One row per logged work entry against a project. Billable rows are the raw
-- material a future WIP / billing slice will turn into invoiced revenue; they
-- are NOT posted here.
--
-- minutes is an INTEGER: time is never float, for the same reason money is
-- never float. One minute is the finest granularity captured.
--
-- rate_paise is a SNAPSHOT of the rate resolved from the effective rate card at
-- capture time. Snapshotting matters for the same reason a sale freezes its
-- tax: a rate raised later must not retroactively reprice time already logged.
-- It is nullable because a non-billable entry has no rate, and because capture
-- may precede a resolvable rate card.
--
-- service_item_id is a nullable FK to the service product the time maps to; a
-- generic time entry need not name one.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS timesheets (
  id               INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id       TEXT    NOT NULL DEFAULT 'default',
  project_id       INTEGER NOT NULL REFERENCES projects(id),
  -- Nullable FK to the service item this time maps to. Application layer
  -- enforces kind = 'service' when present; SQLite cannot express that
  -- cross-row CHECK.
  service_item_id  TEXT    REFERENCES products(id),
  -- Who logged the time. Same audit seam as 0005.
  actor_id         TEXT,
  -- The calendar date the work was performed (YYYY-MM-DD), not when it synced.
  work_date        TEXT    NOT NULL,
  -- Minutes of work. Positive integer; a zero-minute entry is not a log.
  minutes          INTEGER NOT NULL CHECK (minutes > 0),
  -- 1 = billable (counts towards WIP / future invoicing), 0 = non-billable.
  billable         INTEGER NOT NULL DEFAULT 1 CHECK (billable IN (0, 1)),
  -- Snapshot of the resolved rate at capture; NULL for non-billable or
  -- not-yet-resolvable rows. Non-negative paise.
  rate_paise       INTEGER CHECK (rate_paise IS NULL OR rate_paise >= 0),
  narration        TEXT,
  -- A billed timesheet is consumed by a future invoice. Captured now as a flag
  -- so this slice can list unbilled rows; no invoice writes it yet.
  billed           INTEGER NOT NULL DEFAULT 0 CHECK (billed IN (0, 1)),
  created_at       TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- The common query is "all time on this project" and "unbilled billable time on
-- this project" for a future WIP report.
CREATE INDEX IF NOT EXISTS timesheets_project_idx
  ON timesheets (company_id, project_id, work_date);

CREATE INDEX IF NOT EXISTS timesheets_unbilled_idx
  ON timesheets (company_id, project_id, billable, billed);
