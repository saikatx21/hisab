-- Supplier invoices consume received quantities and preserve their cost link.
ALTER TABLE purchase_lines ADD COLUMN grn_line_id INTEGER REFERENCES goods_receipt_lines(id);
CREATE INDEX purchase_lines_company_grn_idx ON purchase_lines(grn_line_id, purchase_id);

CREATE UNIQUE INDEX stock_lots_company_grn_line_unique
  ON stock_lots(company_id, grn_line_id)
  WHERE grn_line_id IS NOT NULL;

CREATE TABLE grn_invoice_matches (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  grn_line_id INTEGER NOT NULL REFERENCES goods_receipt_lines(id),
  purchase_id INTEGER NOT NULL REFERENCES purchases(id),
  purchase_line_id INTEGER NOT NULL REFERENCES purchase_lines(id),
  matched_start_qty_milli INTEGER NOT NULL CHECK (matched_start_qty_milli >= 0),
  matched_quantity_milli INTEGER NOT NULL CHECK (matched_quantity_milli > 0),
  matched_on_hand_qty_milli INTEGER NOT NULL CHECK (
    matched_on_hand_qty_milli >= 0 AND matched_on_hand_qty_milli <= matched_quantity_milli
  ),
  provisional_cost_paise INTEGER NOT NULL CHECK (provisional_cost_paise >= 0),
  invoice_cost_paise INTEGER NOT NULL CHECK (invoice_cost_paise >= 0),
  inventory_variance_paise INTEGER NOT NULL,
  cogs_variance_paise INTEGER NOT NULL,
  invoice_price_approval_user_id INTEGER REFERENCES auth_users(id),
  invoice_price_approval_reason TEXT,
  approved_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, purchase_line_id),
  CHECK (inventory_variance_paise + cogs_variance_paise = invoice_cost_paise - provisional_cost_paise),
  CHECK ((invoice_price_approval_user_id IS NULL) = (invoice_price_approval_reason IS NULL)),
  CHECK (invoice_price_approval_reason IS NULL OR length(trim(invoice_price_approval_reason)) BETWEEN 1 AND 500)
);

CREATE INDEX grn_invoice_matches_company_line_idx
  ON grn_invoice_matches(company_id, grn_line_id, matched_start_qty_milli);

CREATE TRIGGER grn_invoice_match_must_be_next_received_quantity
BEFORE INSERT ON grn_invoice_matches
WHEN NEW.company_id <> (SELECT company_id FROM goods_receipt_lines WHERE id = NEW.grn_line_id)
  OR NEW.matched_start_qty_milli <> COALESCE((
    SELECT SUM(matched_quantity_milli) FROM grn_invoice_matches
     WHERE company_id = NEW.company_id AND grn_line_id = NEW.grn_line_id
  ), 0)
  OR NEW.matched_start_qty_milli + NEW.matched_quantity_milli > COALESCE((
    SELECT quantity_milli FROM goods_receipt_lines
     WHERE company_id = NEW.company_id AND id = NEW.grn_line_id
  ), 0)
  OR NEW.matched_on_hand_qty_milli <> COALESCE((
    SELECT MAX(0,
      MIN(NEW.matched_start_qty_milli + NEW.matched_quantity_milli, gl.quantity_milli) -
      MAX(NEW.matched_start_qty_milli,
        gl.quantity_milli - COALESCE((
          SELECT SUM(sl.qty_remaining_milli) FROM stock_lots sl
           WHERE sl.company_id = NEW.company_id AND sl.grn_line_id = gl.id
        ), 0)
      )
    )
      FROM goods_receipt_lines gl
     WHERE gl.company_id = NEW.company_id AND gl.id = NEW.grn_line_id
  ), -1)
  OR NOT EXISTS (
    SELECT 1
      FROM purchases p
      JOIN purchase_lines pl ON pl.purchase_id = p.id
      JOIN goods_receipt_lines gl ON gl.company_id = NEW.company_id AND gl.id = NEW.grn_line_id
     WHERE p.company_id = NEW.company_id AND p.id = NEW.purchase_id
       AND pl.id = NEW.purchase_line_id AND pl.grn_line_id = NEW.grn_line_id
       AND pl.product_id = gl.product_id
       AND pl.qty * 1000 = NEW.matched_quantity_milli
  )
  OR (NEW.invoice_price_approval_user_id IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM auth_users u
     WHERE u.id = NEW.invoice_price_approval_user_id AND u.company_id = NEW.company_id
  ))
BEGIN
  SELECT RAISE(ABORT, 'GRN invoice match is stale or does not consume the next received quantity for its company and purchase line');
END;

CREATE TRIGGER grn_invoice_match_apply_cost_variance
AFTER INSERT ON grn_invoice_matches
BEGIN
  UPDATE stock_lots
     SET cost_in_paise = cost_in_paise + NEW.inventory_variance_paise + NEW.cogs_variance_paise,
         cost_remaining_paise = cost_remaining_paise + NEW.inventory_variance_paise,
         cost_pending = CASE WHEN NEW.matched_start_qty_milli + NEW.matched_quantity_milli >= (
           SELECT quantity_milli FROM goods_receipt_lines
            WHERE company_id = NEW.company_id AND id = NEW.grn_line_id
         ) THEN 0 ELSE cost_pending END
   WHERE company_id = NEW.company_id AND grn_line_id = NEW.grn_line_id;
END;

CREATE TRIGGER grn_invoice_matches_no_update
BEFORE UPDATE ON grn_invoice_matches
BEGIN
  SELECT RAISE(ABORT, 'GRN invoice match source is immutable');
END;

CREATE TRIGGER grn_invoice_matches_no_delete
BEFORE DELETE ON grn_invoice_matches
BEGIN
  SELECT RAISE(ABORT, 'GRN invoice match source is immutable');
END;
