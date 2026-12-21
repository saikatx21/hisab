-- Manual journal numbering also moves to Room after the company assigns a
-- primary local writer. Preserve that numbering authority across legacy APIs.
CREATE TRIGGER IF NOT EXISTS manual_journals_lock_after_local_writer_assignment
BEFORE INSERT ON manual_journal_entries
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
  SELECT RAISE(ABORT, 'local_primary_writer_owns_journals');
END;
