-- A local primary writer owns Other Income after assignment, including cheque source data.
-- Block legacy Worker writes permanently so a retry cannot create a second voucher.
CREATE TRIGGER IF NOT EXISTS other_income_lock_after_local_writer_assignment
BEFORE INSERT ON other_income_transactions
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
  SELECT RAISE(ABORT, 'local_primary_writer_owns_other_income');
END;
