-- Voucher references are idempotent within a company and voucher type.
-- Company IDs were added in 0026; the original global index incorrectly made
-- one tenant's reference reserve that value for every other tenant.
DROP INDEX IF EXISTS vouchers_ref_idx;

CREATE UNIQUE INDEX IF NOT EXISTS vouchers_company_ref_idx
  ON vouchers (company_id, type, ref)
  WHERE ref IS NOT NULL;
