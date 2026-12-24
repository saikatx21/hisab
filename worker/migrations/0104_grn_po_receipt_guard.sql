-- Keep PO quantity and supplier linkage authoritative at the database write
-- boundary, including concurrent GRN approvals.
ALTER TABLE goods_receipt_lines
  ADD COLUMN over_receipt_approved INTEGER NOT NULL DEFAULT 0
    CHECK (over_receipt_approved IN (0, 1));
ALTER TABLE goods_receipt_lines
  ADD COLUMN over_receipt_approval_user_id INTEGER REFERENCES auth_users(id);

CREATE TRIGGER goods_receipt_po_line_source_guard
BEFORE INSERT ON goods_receipt_lines
WHEN NEW.purchase_order_id IS NOT NULL AND NOT EXISTS (
  SELECT 1
    FROM business_orders o
    JOIN business_order_lines ol
      ON ol.company_id = o.company_id AND ol.order_id = o.id
    JOIN goods_receipts g
      ON g.company_id = NEW.company_id AND g.id = NEW.goods_receipt_id
   WHERE o.company_id = NEW.company_id
     AND o.id = NEW.purchase_order_id
     AND ol.line_no = NEW.purchase_order_line_no
     AND o.order_type = 'purchase'
     AND o.status = 'open'
     AND ol.product_id = NEW.product_id
     AND g.party_id = o.party_id
)
BEGIN
  SELECT RAISE(ABORT, 'GRN purchase order source is stale or does not match supplier and item');
END;

CREATE TRIGGER goods_receipt_po_quantity_guard
BEFORE INSERT ON goods_receipt_lines
WHEN NEW.purchase_order_id IS NOT NULL
  AND NEW.over_receipt_approved = 0
  AND NEW.quantity_milli + COALESCE((
    SELECT SUM(existing.quantity_milli)
      FROM goods_receipt_lines existing
     WHERE existing.company_id = NEW.company_id
       AND existing.purchase_order_id = NEW.purchase_order_id
       AND existing.purchase_order_line_no = NEW.purchase_order_line_no
  ), 0) > (
    SELECT ol.quantity_milli
      FROM business_orders o
      JOIN business_order_lines ol
        ON ol.company_id = o.company_id AND ol.order_id = o.id
     WHERE o.company_id = NEW.company_id
       AND o.id = NEW.purchase_order_id
       AND ol.line_no = NEW.purchase_order_line_no
       AND o.order_type = 'purchase'
       AND o.status = 'open'
  )
BEGIN
  SELECT RAISE(ABORT, 'GRN exceeds open PO quantity without owner over-receipt approval');
END;

CREATE TRIGGER goods_receipt_over_receipt_evidence_guard
BEFORE INSERT ON goods_receipt_lines
WHEN (NEW.over_receipt_approved = 1) <> (NEW.over_receipt_approval_user_id IS NOT NULL)
  OR (NEW.over_receipt_approved = 1 AND NOT EXISTS (
    SELECT 1 FROM auth_users u
     WHERE u.id = NEW.over_receipt_approval_user_id
       AND u.company_id = NEW.company_id
  ))
BEGIN
  SELECT RAISE(ABORT, 'GRN over-receipt approval identity is invalid');
END;
