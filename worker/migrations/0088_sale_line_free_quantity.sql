-- Preserve same-SKU promotional free units on immutable sale line snapshots.
-- sale_lines.qty is total delivered quantity; taxable value still comes from
-- the paid quantity calculated by the sale request.
ALTER TABLE sale_lines ADD COLUMN free_qty INTEGER NOT NULL DEFAULT 0
  CHECK (free_qty BETWEEN 0 AND 100000);

CREATE TRIGGER sale_line_free_qty_immutable
BEFORE UPDATE OF free_qty ON sale_lines
WHEN NEW.free_qty IS NOT OLD.free_qty
BEGIN
  SELECT RAISE(ABORT, 'sale line free quantity is immutable');
END;
