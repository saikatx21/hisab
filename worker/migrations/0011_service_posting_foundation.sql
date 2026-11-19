-- Phase 3 Slice D: service posting FOUNDATION (accounts + TDS config + framework).
--
-- Additive. It does not edit an applied migration and it does not touch the
-- deferred 0006 draft. CRITICALLY it introduces NO posting: it adds the chart-
-- of-accounts entries, the accounting-framework flag, and the date-effective TDS
-- configuration that a LATER, separately approved service-billing slice will
-- post against. No revenue, WIP, advance-GST or deferred-revenue voucher is
-- written by anything here, so the trial balance is unchanged.
--
-- Source: docs/answer.md (Chartered Accountant answers to docs/phase3-ca-brief.md),
-- position date 13 Oct 2026, FY 2026-27. Rates/sections/thresholds below are
-- SEED VALUES loaded with their effective dates, never hardcoded in app code.
-- Items the CA flagged [verify] are seeded AND flagged in the `verify` column so
-- the reviewing CA can confirm before the billing slice goes live.
--
-- MONEY IS INTEGER PAISE. Rates are stored in BASIS POINTS (1000 = 10%), the
-- same unit the GST engine already uses, so no float ever touches a rate.

-- ---------------------------------------------------------------------------
-- New chart-of-accounts entries (CA "Ledger accounts" table).
--
-- Names follow Indian convention; Schedule III grouping is documented in
-- docs/answer.md. Codes are new and do not collide with 0002/0004 seeds. These
-- are seeded now so the accounts exist for the billing slice; nothing posts to
-- them in this migration.
-- ---------------------------------------------------------------------------
INSERT OR IGNORE INTO accounts (code, name, type) VALUES
  -- Over-time revenue recognised but not yet invoiced (Ind AS 115 contract asset).
  ('1110', 'Unbilled Revenue',          'asset'),
  -- Point-in-time service engagements carried at cost (Ind AS 2).
  ('1210', 'Work-in-Progress (Services)','asset'),
  -- Client-deducted TDS we claim against income tax (s.194J/194C etc.).
  ('1330', 'TDS Receivable',            'asset'),
  -- TDS booked but not yet reflected in 26AS/AIS; a recoverable sub-ledger.
  ('1340', 'TDS Mismatch / Recoverable','asset'),
  -- Advance/retainer received before supply (GST paid on receipt, see Q3).
  ('2010', 'Advance from Customer',     'liability'),
  -- Retainer/AMC billed up front, recognised over the period (contract liability).
  ('2020', 'Deferred Revenue',          'liability'),
  -- Amount owed back to a customer on cancellation/overbilling.
  ('2030', 'Refund Liability',          'liability'),
  -- Direct cost of services recognised at point-in-time delivery (from WIP).
  ('5110', 'Cost of Services',          'expense');

-- ---------------------------------------------------------------------------
-- Accounting framework flag (CA Q1/Q2 applicability note).
--
-- Ind AS 115 / Ind AS 2 behaviour applies only to Ind AS entities; others follow
-- AS 9 / ICDS-IV. The over-time vs point-in-time recognition engine must read
-- this. Default 'as' is the safe, more common SME case, but it is a decision the
-- entity's CA must confirm before the billing slice is activated — recorded as an
-- open item in docs/phase3-service-foundation-scope.md.
-- ---------------------------------------------------------------------------
INSERT OR IGNORE INTO settings (key, value) VALUES
  ('accounting_framework', 'as'),           -- 'as' | 'ind_as'  (pending CA sign-off)
  ('accounting_framework_confirmed', '0');  -- 1 once the CA confirms the entity's framework

-- ---------------------------------------------------------------------------
-- Date-effective TDS section master (CA Q4).
--
-- Rates in basis points, thresholds in paise. single_threshold_paise is the
-- per-payment trigger; annual_threshold_paise the per-payee-per-FY trigger
-- (NULL where not applicable). The CLIENT deducts and tests thresholds; we only
-- record what was deducted and reconcile to 26AS. These rows are the reference
-- the service master maps to, and are validated/looked up by document date.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS tds_section_master (
  id                      INTEGER PRIMARY KEY AUTOINCREMENT,
  section_code            TEXT    NOT NULL,   -- '194J_b', '194J_a', '194C', '194H', '194O'
  description             TEXT    NOT NULL,
  payee_type              TEXT    NOT NULL DEFAULT 'any'
                          CHECK (payee_type IN ('any', 'individual_huf', 'other')),
  rate_bps                INTEGER NOT NULL CHECK (rate_bps >= 0),
  single_threshold_paise  INTEGER CHECK (single_threshold_paise IS NULL OR single_threshold_paise >= 0),
  annual_threshold_paise  INTEGER CHECK (annual_threshold_paise IS NULL OR annual_threshold_paise >= 0),
  act_reference           TEXT    NOT NULL DEFAULT '',   -- 1961 s.194x / 2025 s.393 table serial
  effective_from          TEXT    NOT NULL,              -- YYYY-MM-DD inclusive
  effective_to            TEXT,                          -- NULL = open-ended
  -- 1 = the CA flagged this value [verify]; must be confirmed before go-live.
  verify                  INTEGER NOT NULL DEFAULT 0 CHECK (verify IN (0, 1)),
  CHECK (effective_to IS NULL OR effective_to >= effective_from)
);

CREATE INDEX IF NOT EXISTS tds_section_master_lookup_idx
  ON tds_section_master (section_code, payee_type, effective_from);

-- Seed values from docs/answer.md Q4. Thresholds: ₹50,000 = 5_000_000 paise,
-- ₹30,000 = 3_000_000, ₹1,00,000 = 10_000_000, ₹20,000 = 2_000_000,
-- ₹5,00,000 = 50_000_000.
INSERT INTO tds_section_master
  (section_code, description, payee_type, rate_bps,
   single_threshold_paise, annual_threshold_paise, act_reference,
   effective_from, effective_to, verify) VALUES
  -- 194J(b) professional: 10%, annual ₹50,000 (threshold raised 1 Apr 2025).
  ('194J_b', 'Professional services (194J(b))', 'any', 1000,
   NULL, 5000000, '194J(b) / 2025 s.393 Tbl Sl.6(iii).D(b)', '2025-04-01', NULL, 0),
  -- 194J(a) technical / call centre: 2%, annual ₹50,000.
  ('194J_a', 'Technical / call-centre services (194J(a))', 'any', 200,
   NULL, 5000000, '194J(a) / 2025 s.393 Tbl Sl.6(iii).D(a)', '2025-04-01', NULL, 0),
  -- 194C contractor, individual/HUF: 1%; single ₹30,000 or aggregate ₹1,00,000.
  ('194C', 'Works / service contract (194C)', 'individual_huf', 100,
   3000000, 10000000, '194C / 2025 s.393 contractor [verify serial]', '2010-07-01', NULL, 1),
  -- 194C contractor, others: 2%.
  ('194C', 'Works / service contract (194C)', 'other', 200,
   3000000, 10000000, '194C / 2025 s.393 contractor [verify serial]', '2010-07-01', NULL, 1),
  -- 194H commission/brokerage: 2% (from 1 Oct 2024), annual ₹20,000 [verify].
  ('194H', 'Commission / brokerage (194H)', 'any', 200,
   NULL, 2000000, '194H / 2025 s.393 commission [verify serial]', '2024-10-01', NULL, 1),
  -- 194-O e-commerce operator: 0.1%, ₹5,00,000 (individual/HUF) [verify].
  ('194O', 'E-commerce operator payment (194-O)', 'individual_huf', 10,
   NULL, 50000000, '194-O / 2025 s.393 [verify serial]', '2024-10-01', NULL, 1);

-- ---------------------------------------------------------------------------
-- Service -> TDS section mapping (CA Q4 rule 1: mapping is by service type /
-- contract nature, and a single invoice may mix sections, so this is per
-- service item). company_id scopes it to the server-side company boundary.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS service_tds_map (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL DEFAULT 'default',
  product_id    TEXT    NOT NULL REFERENCES products(id),
  section_code  TEXT    NOT NULL,            -- references tds_section_master.section_code
  effective_from TEXT   NOT NULL,
  effective_to  TEXT,
  CHECK (effective_to IS NULL OR effective_to >= effective_from)
);

CREATE UNIQUE INDEX IF NOT EXISTS service_tds_map_open_idx
  ON service_tds_map (company_id, product_id)
  WHERE effective_to IS NULL;

CREATE INDEX IF NOT EXISTS service_tds_map_lookup_idx
  ON service_tds_map (company_id, product_id, effective_from);

-- ---------------------------------------------------------------------------
-- Lower / nil TDS deduction certificate overrides (CA Q4 rule 5, s.197).
-- Per client and section, with a validity window and an optional amount cap.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS client_tds_override (
  id                INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id        TEXT    NOT NULL DEFAULT 'default',
  client_ref        TEXT    NOT NULL,         -- the deducting client
  section_code      TEXT    NOT NULL,
  certificate_no    TEXT    NOT NULL,
  override_rate_bps INTEGER NOT NULL CHECK (override_rate_bps >= 0),
  amount_cap_paise  INTEGER CHECK (amount_cap_paise IS NULL OR amount_cap_paise >= 0),
  valid_from        TEXT    NOT NULL,
  valid_to          TEXT    NOT NULL,
  CHECK (valid_to >= valid_from)
);

CREATE INDEX IF NOT EXISTS client_tds_override_lookup_idx
  ON client_tds_override (company_id, client_ref, section_code, valid_from);
