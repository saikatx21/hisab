-- Service advances and TDS receipts belong to the local primary writer after
-- assignment. Preserve the assignment permanently through the immutable event log.
CREATE TRIGGER IF NOT EXISTS service_receipts_lock_after_local_writer_assignment
BEFORE INSERT ON service_receipts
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
  SELECT RAISE(ABORT, 'local_primary_writer_owns_service_receipts');
END;
