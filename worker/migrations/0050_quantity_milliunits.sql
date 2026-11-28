-- Fixed-point stock quantities. Legacy qty columns remain readable for older
-- clients; milli-unit columns are authoritative for ledger arithmetic.
ALTER TABLE stock_lots ADD COLUMN qty_in_milli INTEGER NOT NULL DEFAULT 0 CHECK (qty_in_milli >= 0);
ALTER TABLE stock_lots ADD COLUMN qty_remaining_milli INTEGER NOT NULL DEFAULT 0 CHECK (qty_remaining_milli >= 0);

UPDATE stock_lots SET qty_in_milli = qty_in * 1000, qty_remaining_milli = qty_remaining * 1000;

CREATE TRIGGER stock_lots_quantity_legacy_insert
AFTER INSERT ON stock_lots
WHEN NEW.qty_in_milli = 0 AND NEW.qty_in > 0
BEGIN
  UPDATE stock_lots SET qty_in_milli = NEW.qty_in * 1000,
                         qty_remaining_milli = NEW.qty_remaining * 1000
   WHERE id = NEW.id;
END;

CREATE TRIGGER stock_lots_quantity_legacy_update
AFTER UPDATE OF qty_in, qty_remaining ON stock_lots
WHEN NEW.qty_in IS NOT OLD.qty_in OR NEW.qty_remaining IS NOT OLD.qty_remaining
BEGIN
  UPDATE stock_lots SET qty_in_milli = CAST(ROUND(NEW.qty_in * 1000) AS INTEGER),
                         qty_remaining_milli = CAST(ROUND(NEW.qty_remaining * 1000) AS INTEGER)
   WHERE id = NEW.id;
END;

CREATE TRIGGER stock_lots_quantity_milli_update
AFTER UPDATE OF qty_in_milli, qty_remaining_milli ON stock_lots
WHEN NEW.qty_in_milli IS NOT OLD.qty_in_milli OR NEW.qty_remaining_milli IS NOT OLD.qty_remaining_milli
BEGIN
  UPDATE stock_lots SET qty_in = NEW.qty_in_milli / 1000.0,
                         qty_remaining = NEW.qty_remaining_milli / 1000.0
   WHERE id = NEW.id;
END;
