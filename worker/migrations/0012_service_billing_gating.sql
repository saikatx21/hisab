-- Phase 3 Slice D.1: service billing GATING + TDS refinement (CA final answers).
--
-- Additive. No posting. Source: docs/answer.md "Final determinations on the five
-- residual items" (the superseding CA opinion). This migration encodes the
-- determinations as config and structure so the (later, separately approved)
-- posting steps can read them. It writes NO voucher, so the trial balance is
-- unchanged.
--
-- The hard control this migration establishes: the posting engine MUST refuse to
-- post for an engagement type whose status is not APPROVED (CA item 5). This
-- migration creates the table and the status column; the posting step enforces it
-- in code and a test. Entity facts (item 1) and the management/CA signatures
-- (item 5) are inputs the system cannot supply and are recorded here as unset.
--
-- MONEY INTEGER PAISE. RATES BASIS POINTS. No float, nothing hardcoded in app code.

-- ---------------------------------------------------------------------------
-- TDS refinement (CA final determination 2).
--
-- The 1961-Act sections are confirmed under the Income-tax Act 2025 section
-- 393(1) tables with no change in rate or threshold. Each row gets its 2025 Act
-- PAYMENT CODE, used by return filing and 26AS/AIS matching. 194-O is 0.1%
-- (NOT the pre-Oct-2024 1%). All previously [verify]-flagged rows are now
-- confirmed, so their verify flag is cleared.
-- ---------------------------------------------------------------------------
ALTER TABLE tds_section_master ADD COLUMN payment_code TEXT;

-- Set payment codes and clear the verify flag now the CA has confirmed them.
-- Codes per docs/answer.md determination 2 table.
UPDATE tds_section_master SET payment_code = '1023', verify = 0
  WHERE section_code = '194C' AND payee_type = 'individual_huf';
UPDATE tds_section_master SET payment_code = '1024', verify = 0
  WHERE section_code = '194C' AND payee_type = 'other';
UPDATE tds_section_master SET payment_code = '1006', verify = 0
  WHERE section_code = '194H';
UPDATE tds_section_master SET payment_code = '1035', verify = 0
  WHERE section_code = '194O';
UPDATE tds_section_master SET payment_code = '1026', verify = 0
  WHERE section_code = '194J_a';
UPDATE tds_section_master SET payment_code = '1027', verify = 0
  WHERE section_code = '194J_b';

-- ---------------------------------------------------------------------------
-- Accounting-framework entity facts (CA final determination 1).
--
-- Ind AS is the working default; the AS 9 path is switchable. The flag is set
-- from entity facts the system cannot see, so they are recorded at onboarding
-- and the framework is CA-approved. Stored as settings (unset until onboarding).
-- ---------------------------------------------------------------------------
INSERT OR IGNORE INTO settings (key, value) VALUES
  ('entity_listed',                 ''),   -- '1'/'0' once known
  ('entity_net_worth_paise',        ''),   -- integer paise once known (>= 250 cr => Ind AS)
  ('entity_in_ind_as_group',        ''),   -- '1'/'0' holding/subsidiary/associate/JV of an Ind AS co
  ('entity_ind_as_voluntary',       ''),   -- '1'/'0' voluntarily adopted (irreversible)
  ('accounting_framework_basis',    '');   -- free text: how the framework flag was derived, for the CA note

-- ---------------------------------------------------------------------------
-- Service engagement types (CA final determination 5): the performance-
-- obligation classification table that drives recognition and tax method.
--
-- CRITICAL CONTROL: status is PROPOSED on creation and must become APPROVED only
-- when BOTH management and the CA have signed (approved_by_management AND
-- approved_by_ca set). The posting engine refuses any engagement type whose
-- status is not APPROVED. This migration seeds the CA's PROPOSED starting table;
-- it approves nothing.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS service_engagement_type (
  id                     INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id             TEXT    NOT NULL DEFAULT 'default',
  code                   TEXT    NOT NULL,     -- stable handle, e.g. 'TM_HOURLY'
  description            TEXT    NOT NULL,
  -- Book recognition (Ind AS 115 / AS 9). CA determination 1/5.
  recognition_method     TEXT    NOT NULL
                         CHECK (recognition_method IN
                           ('OVER_TIME_INPUT', 'OVER_TIME_OUTPUT',
                            'OVER_TIME_RIGHT_TO_INVOICE', 'POINT_IN_TIME')),
  measure_of_progress    TEXT    NOT NULL DEFAULT '',
  -- Income-tax method (s.57 IT Act 2025 / s.43CB). CA determination 4.
  tax_method             TEXT    NOT NULL
                         CHECK (tax_method IN
                           ('POC', 'PROJECT_COMPLETION_LE_90D', 'STRAIGHT_LINE')),
  contract_duration_days INTEGER CHECK (contract_duration_days IS NULL OR contract_duration_days >= 0),
  -- GST advance basis (CA determination 3). Default INCLUSIVE.
  advance_tax_basis      TEXT    NOT NULL DEFAULT 'INCLUSIVE'
                         CHECK (advance_tax_basis IN ('INCLUSIVE', 'EXCLUSIVE')),
  -- Default TDS section for this engagement type (per-line override still allowed).
  tds_section_code       TEXT,
  -- Sign-off trail. status is the posting gate.
  status                 TEXT    NOT NULL DEFAULT 'PROPOSED'
                         CHECK (status IN ('PROPOSED', 'APPROVED')),
  assessed_by            TEXT,
  assessed_on            TEXT,
  approved_by_management TEXT,
  approved_by_ca         TEXT,
  approved_on            TEXT,
  created_at             TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  -- A row may only be APPROVED when both sign-offs are present. Enforced in the
  -- DB so no code path can flip status without the signatures.
  CHECK (status = 'PROPOSED' OR
         (approved_by_management IS NOT NULL AND approved_by_ca IS NOT NULL))
);

CREATE UNIQUE INDEX IF NOT EXISTS service_engagement_type_code_idx
  ON service_engagement_type (company_id, code);

-- Seed the CA's PROPOSED classification (docs/answer.md determination 5). Every
-- row is PROPOSED with no signatures: nothing is postable until signed.
INSERT INTO service_engagement_type
  (code, description, recognition_method, measure_of_progress, tax_method,
   contract_duration_days, advance_tax_basis, tds_section_code, status) VALUES
  ('TM_HOURLY', 'Time and material / hourly',
   'OVER_TIME_RIGHT_TO_INVOICE', 'Hours x rate-card rate', 'POC',
   NULL, 'INCLUSIVE', '194J_a', 'PROPOSED'),
  ('FIXED_CONSULTING', 'Fixed-fee consulting / advisory',
   'OVER_TIME_INPUT', 'Input: hours or cost to total estimated', 'POC',
   NULL, 'INCLUSIVE', '194J_b', 'PROPOSED'),
  ('IMPL_CUSTOMER_ENV', 'Implementation / development on customer-owned environment',
   'OVER_TIME_INPUT', 'Input: cost-to-cost', 'POC',
   NULL, 'INCLUSIVE', '194J_b', 'PROPOSED'),
  ('DEV_NO_RIGHT_TO_PAY', 'Development, no enforceable right to payment for work to date',
   'POINT_IN_TIME', 'Acceptance', 'POC',
   NULL, 'INCLUSIVE', '194J_b', 'PROPOSED'),
  ('RETAINER_AMC_TIME', 'Retainer / AMC (time-based, stand-ready)',
   'OVER_TIME_RIGHT_TO_INVOICE', 'Time elapsed, daily straight-line', 'STRAIGHT_LINE',
   NULL, 'INCLUSIVE', '194J_a', 'PROPOSED'),
  ('AMC_FIXED_VISITS', 'AMC with fixed visits or defined deliverables',
   'OVER_TIME_OUTPUT', 'Output: visits delivered / total', 'POC',
   NULL, 'INCLUSIVE', '194C', 'PROPOSED'),
  ('CERT_SIGNOFF', 'Certification / audit sign-off deliverable',
   'POINT_IN_TIME', 'Acceptance or issue of report', 'PROJECT_COMPLETION_LE_90D',
   NULL, 'INCLUSIVE', '194J_b', 'PROPOSED');
