-- Preserve the legal evidence used when a credit note reduces output GST.
-- Existing commercial-only notes intentionally retain unknown/no-evidence defaults.
ALTER TABLE credit_notes ADD COLUMN tax_incidence_not_passed INTEGER NOT NULL DEFAULT 0
  CHECK (tax_incidence_not_passed IN (0, 1));
ALTER TABLE credit_notes ADD COLUMN recipient_itc_status TEXT NOT NULL DEFAULT 'unknown'
  CHECK (recipient_itc_status IN ('unknown', 'not_applicable', 'not_claimed', 'reversed'));
ALTER TABLE credit_notes ADD COLUMN annual_return_not_filed INTEGER NOT NULL DEFAULT 0
  CHECK (annual_return_not_filed IN (0, 1));
ALTER TABLE credit_notes ADD COLUMN annual_return_filed_on TEXT;
