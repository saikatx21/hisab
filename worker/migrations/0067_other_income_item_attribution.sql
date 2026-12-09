-- Optional item attribution for management-only Other Income item reports.
-- Saved names preserve the historical label and do not affect the voucher.
ALTER TABLE other_income_transactions ADD COLUMN item_id TEXT;
ALTER TABLE other_income_transactions ADD COLUMN item_name TEXT;

CREATE INDEX IF NOT EXISTS idx_other_income_company_item_date
  ON other_income_transactions (company_id, item_id, txn_date);

CREATE TRIGGER IF NOT EXISTS other_income_item_snapshot_insert
BEFORE INSERT ON other_income_transactions
WHEN (NEW.item_id IS NULL) != (NEW.item_name IS NULL)
BEGIN
  SELECT RAISE(ABORT, 'other income item id and name snapshot must be set together');
END;

CREATE TRIGGER IF NOT EXISTS other_income_item_snapshot_update
BEFORE UPDATE OF company_id, item_id, item_name ON other_income_transactions
WHEN (NEW.item_id IS NULL) != (NEW.item_name IS NULL)
BEGIN
  SELECT RAISE(ABORT, 'other income item id and name snapshot must be set together');
END;
