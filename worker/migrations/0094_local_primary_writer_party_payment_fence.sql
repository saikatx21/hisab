-- A local primary writer owns company party payments after assignment.
-- Receipts remain available to the Worker; only legacy payment inserts are fenced.
CREATE TRIGGER IF NOT EXISTS party_payment_lock_after_local_writer_assignment
BEFORE INSERT ON party_transactions
WHEN NEW.kind = 'payment'
 AND EXISTS (
   SELECT 1
     FROM offline_sync_device_events
    WHERE company_id = NEW.company_id
      AND CASE
            WHEN json_valid(after_json) THEN json_extract(after_json, '$.is_primary_writer')
            ELSE 0
          END = 1
 )
BEGIN
  SELECT RAISE(ABORT, 'local_primary_writer_owns_party_payments');
END;
