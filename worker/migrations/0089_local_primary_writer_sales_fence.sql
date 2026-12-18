-- Once a primary local writer is assigned, its invoice counter may advance
-- offline without D1 seeing the new numbers. Keep legacy Worker sales from
-- reusing those numbers, even if the device is later revoked.
CREATE TRIGGER IF NOT EXISTS sales_lock_after_local_writer_assignment
BEFORE INSERT ON sales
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
  SELECT RAISE(ABORT, 'local_primary_writer_owns_sales');
END;
