-- Estimates and proforma invoices are non-posting sale documents. Keep them
-- in the immutable business-order register, with their own document identity.
ALTER TABLE business_orders
  ADD COLUMN document_kind TEXT NOT NULL DEFAULT 'order'
  CHECK (document_kind IN ('order', 'estimate', 'proforma_invoice'));

CREATE TRIGGER business_orders_document_kind_immutable
BEFORE UPDATE OF document_kind ON business_orders
WHEN NEW.document_kind <> OLD.document_kind
BEGIN
  SELECT RAISE(ABORT, 'business order document kind is immutable');
END;
