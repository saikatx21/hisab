-- Snapshot the destination bank account for UPI/card sale settlements.
-- The general sale voucher remains the single ledger posting; this field
-- attributes its payment line to the selected bank account register without
-- posting a second deposit voucher.

ALTER TABLE sale_payments ADD COLUMN bank_account_id TEXT REFERENCES bank_accounts(id);

CREATE INDEX IF NOT EXISTS sale_payments_company_bank_idx
  ON sale_payments (company_id, bank_account_id, sale_ref);
