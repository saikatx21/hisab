-- Optional descriptive category snapshot for the Other Income category report.
-- Category labels never select or alter the ledger account used by a voucher.
ALTER TABLE other_income_transactions ADD COLUMN category_name TEXT;

CREATE INDEX IF NOT EXISTS idx_other_income_company_category_date
  ON other_income_transactions (company_id, category_name, txn_date);

CREATE TRIGGER IF NOT EXISTS other_income_category_snapshot_insert
BEFORE INSERT ON other_income_transactions
WHEN NEW.category_name IS NOT NULL AND
     (NEW.category_name != TRIM(NEW.category_name) OR LENGTH(NEW.category_name) NOT BETWEEN 1 AND 100)
BEGIN
  SELECT RAISE(ABORT, 'other income category must be a trimmed name of 1 to 100 characters');
END;

CREATE TRIGGER IF NOT EXISTS other_income_category_snapshot_update
BEFORE UPDATE OF company_id, category_name ON other_income_transactions
WHEN NEW.category_name IS NOT NULL AND
     (NEW.category_name != TRIM(NEW.category_name) OR LENGTH(NEW.category_name) NOT BETWEEN 1 AND 100)
BEGIN
  SELECT RAISE(ABORT, 'other income category must be a trimmed name of 1 to 100 characters');
END;
