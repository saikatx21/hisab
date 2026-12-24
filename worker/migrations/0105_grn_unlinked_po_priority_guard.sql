-- Recheck approved-PO cost precedence at the receipt write boundary.
CREATE TRIGGER goods_receipt_unlinked_po_priority_guard
BEFORE INSERT ON goods_receipt_lines
WHEN NEW.purchase_order_id IS NULL AND EXISTS (
  SELECT 1
    FROM goods_receipts g
    JOIN business_orders o ON o.company_id = g.company_id
    JOIN business_order_lines ol ON ol.company_id = o.company_id AND ol.order_id = o.id
   WHERE g.company_id = NEW.company_id AND g.id = NEW.goods_receipt_id
     AND o.order_type = 'purchase' AND o.status = 'open'
     AND (g.party_id IS NULL OR o.party_id = g.party_id)
     AND ol.product_id = NEW.product_id
     AND ol.quantity_milli > COALESCE((
       SELECT SUM(existing.quantity_milli)
         FROM goods_receipt_lines existing
        WHERE existing.company_id = o.company_id
          AND existing.purchase_order_id = o.id
          AND existing.purchase_order_line_no = ol.line_no
     ), 0)
)
BEGIN
  SELECT RAISE(ABORT, 'GRN open purchase order price takes precedence');
END;
