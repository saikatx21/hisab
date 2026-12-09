-- Optional item attribution for the management-only Expense Item Report.
-- This is a name snapshot, so renaming an item cannot rewrite prior reports.
-- It does not change the expense voucher, category, amount, tax, or cash/bank posting.
ALTER TABLE expense_transactions ADD COLUMN item_id TEXT;
ALTER TABLE expense_transactions ADD COLUMN item_name TEXT;

CREATE INDEX IF NOT EXISTS idx_expense_transactions_company_item_date
  ON expense_transactions (company_id, item_id, txn_date);

CREATE TRIGGER IF NOT EXISTS expense_item_snapshot_insert
BEFORE INSERT ON expense_transactions
WHEN (NEW.item_id IS NULL) != (NEW.item_name IS NULL)
BEGIN
  SELECT RAISE(ABORT, 'expense item id and name snapshot must be set together');
END;

CREATE TRIGGER IF NOT EXISTS expense_item_snapshot_update
BEFORE UPDATE OF company_id, item_id, item_name ON expense_transactions
WHEN (NEW.item_id IS NULL) != (NEW.item_name IS NULL)
BEGIN
  SELECT RAISE(ABORT, 'expense item id and name snapshot must be set together');
END;
