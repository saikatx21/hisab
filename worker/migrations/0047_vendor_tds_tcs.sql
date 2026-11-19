-- F26: TDS Hisab deducts when PAYING a vendor, and TCS Hisab collects from a
-- buyer (s.206C).
--
-- TDS_RECEIVABLE (1330, migration 0011) is the OTHER direction: tax a CLIENT
-- deducts from money owed TO Hisab. This is the mirror — tax HISAB deducts
-- from money owed BY Hisab to a vendor. Both exist because a business is
-- both payer and payee of TDS; resolveTds() (services.js) is reused as-is
-- for this direction, since rate/date/payee-type resolution is identical —
-- only which account the deducted amount posts to differs.
--
-- vendor_tds_deductions is additive, posts NOTHING by itself: the deduction
-- is posted at RUNTIME by the party-payment route in the same batch as the
-- party_transactions row (see ledger.js vendorPaymentTdsVoucherLines).
CREATE TABLE IF NOT EXISTS vendor_tds_deductions (
  id                 INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id         TEXT    NOT NULL DEFAULT 'default',
  party_transaction_id INTEGER NOT NULL REFERENCES party_transactions(id),
  section_code       TEXT    NOT NULL,
  gross_paise        INTEGER NOT NULL CHECK (gross_paise > 0),
  tds_paise          INTEGER NOT NULL CHECK (tds_paise >= 0),
  net_paise          INTEGER NOT NULL CHECK (net_paise >= 0),
  created_at         TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (tds_paise + net_paise = gross_paise)
);

CREATE INDEX IF NOT EXISTS idx_vendor_tds_company_txn
  ON vendor_tds_deductions (company_id, party_transaction_id);

-- TCS: mirrors tds_section_master's shape (0011) for the same reason
-- resolveTds() is reused — rate/date resolution is identical machinery,
-- different master table and a different direction of tax flow. Seeded
-- with s.206C(1H) (sale of goods, the only TCS head likely to apply to a
-- generic POS without a motor-vehicle/scrap/forest-produce business line),
-- flagged verify=1 like every other CA-pending rate in this schema.
CREATE TABLE IF NOT EXISTS tcs_section_master (
  id                      INTEGER PRIMARY KEY AUTOINCREMENT,
  section_code            TEXT    NOT NULL,
  description             TEXT    NOT NULL,
  rate_bps                INTEGER NOT NULL CHECK (rate_bps >= 0),
  -- s.206C(1H): TCS applies only once a buyer's aggregate purchases in the
  -- FY cross this threshold — not a per-transaction threshold like most TDS
  -- sections, which is why the running-total check lives in the route, not
  -- here (a single row cannot express "track a buyer-year running sum").
  annual_threshold_paise  INTEGER CHECK (annual_threshold_paise IS NULL OR annual_threshold_paise >= 0),
  act_reference           TEXT    NOT NULL DEFAULT '',
  effective_from          TEXT    NOT NULL,
  effective_to            TEXT,
  verify                  INTEGER NOT NULL DEFAULT 0 CHECK (verify IN (0, 1)),
  CHECK (effective_to IS NULL OR effective_to >= effective_from)
);

CREATE INDEX IF NOT EXISTS tcs_section_master_lookup_idx
  ON tcs_section_master (section_code, effective_from);

INSERT INTO tcs_section_master
  (section_code, description, rate_bps, annual_threshold_paise, act_reference, effective_from, effective_to, verify) VALUES
  ('206C_1H', 'Sale of goods (s.206C(1H))', 10, 5000000000, 's.206C(1H) / 2025 s.393 equivalent [verify serial]', '2020-10-01', NULL, 1);

-- One row per sale that actually had TCS collected, so the per-buyer-per-FY
-- running total is a plain SUM over this table rather than re-deriving it
-- from sales (which has no party_id — TCS only applies to a party-linked
-- credit sale, a narrower case than every cash-counter sale this POS
-- otherwise records).
CREATE TABLE IF NOT EXISTS party_tcs_collections (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id      TEXT    NOT NULL DEFAULT 'default',
  party_id        INTEGER NOT NULL REFERENCES parties(id),
  section_code    TEXT    NOT NULL,
  financial_year  TEXT    NOT NULL,  -- 'YYYY-YY', e.g. '2026-27'
  sale_ref        TEXT    NOT NULL,
  gross_paise     INTEGER NOT NULL CHECK (gross_paise > 0),
  tcs_paise       INTEGER NOT NULL CHECK (tcs_paise >= 0),
  created_at      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_party_tcs_company_sale
  ON party_tcs_collections (company_id, sale_ref);

CREATE INDEX IF NOT EXISTS idx_party_tcs_party_fy
  ON party_tcs_collections (company_id, party_id, financial_year);
