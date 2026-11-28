-- Stock adjustment quantity is also stored in fixed-point milli-units.
ALTER TABLE stock_adjustments ADD COLUMN qty_milli INTEGER NOT NULL DEFAULT 0 CHECK (qty_milli >= 0);
UPDATE stock_adjustments SET qty_milli = qty * 1000;

CREATE TRIGGER stock_adjustments_quantity_legacy_insert
AFTER INSERT ON stock_adjustments
WHEN NEW.qty_milli = 0 AND NEW.qty > 0
BEGIN
  UPDATE stock_adjustments SET qty_milli = NEW.qty * 1000 WHERE id = NEW.id;
END;

CREATE TRIGGER stock_adjustments_quantity_milli_update
AFTER UPDATE OF qty_milli ON stock_adjustments
WHEN NEW.qty_milli IS NOT OLD.qty_milli
BEGIN
  UPDATE stock_adjustments SET qty = NEW.qty_milli / 1000.0 WHERE id = NEW.id;
END;
