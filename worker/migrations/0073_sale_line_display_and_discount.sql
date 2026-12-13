-- Snapshot optional display-only count and pre-supply taxable discounts on
-- immutable sale lines. Stock quantity and FIFO remain driven by qty alone.
ALTER TABLE sale_lines ADD COLUMN discount_paise INTEGER NOT NULL DEFAULT 0
  CHECK (discount_paise >= 0);
ALTER TABLE sale_lines ADD COLUMN display_count TEXT;
ALTER TABLE sale_lines ADD COLUMN count_label TEXT;

CREATE TRIGGER sale_line_display_fields_validate_insert
BEFORE INSERT ON sale_lines
WHEN (NEW.display_count IS NOT NULL AND
      (LENGTH(NEW.display_count) > 32 OR NEW.display_count != TRIM(NEW.display_count)))
  OR (NEW.count_label IS NOT NULL AND
      (LENGTH(NEW.count_label) NOT BETWEEN 1 AND 30 OR NEW.count_label != TRIM(NEW.count_label)))
BEGIN
  SELECT RAISE(ABORT, 'sale line display fields are invalid');
END;
