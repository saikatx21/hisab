-- A local primary writer owns company Expense entries after assignment.
-- The fence is permanent so retries cannot create a second voucher.
CREATE TRIGGER IF NOT EXISTS expense_lock_after_local_writer_assignment
BEFORE INSERT ON expense_transactions
WHEN EXISTS (
  SELECT 1
    FROM offline_sync_device_events
   WHERE company_id = NEW.company_id
     AND CASE
           WHEN json_valid(after_json) THEN json_extract(after_json, '$.is_primary_writer')
           ELSE 0
         END = 1
)
BEGIN
  SELECT RAISE(ABORT, 'local_primary_writer_owns_expense');
END;
