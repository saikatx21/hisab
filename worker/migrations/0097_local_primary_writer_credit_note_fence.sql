-- A local primary writer owns credit-note writes after company assignment.
-- Keep direct legacy inserts fenced as well as the Worker route.
CREATE TRIGGER IF NOT EXISTS credit_note_lock_after_local_writer_assignment
BEFORE INSERT ON credit_notes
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
  SELECT RAISE(ABORT, 'local_primary_writer_owns_credit_notes');
END;
