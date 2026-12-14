-- Give non-posting order documents their own company-scoped FY series.
-- Existing rows retain a NULL number; new documents receive one atomically
-- with the order insert using the existing invoice_series counter table.
ALTER TABLE business_orders ADD COLUMN document_no TEXT;

CREATE UNIQUE INDEX business_orders_company_document_no_unique
  ON business_orders (company_id, document_no)
  WHERE document_no IS NOT NULL;

CREATE TRIGGER business_orders_document_no_immutable
BEFORE UPDATE OF document_no ON business_orders
WHEN NEW.document_no IS NOT OLD.document_no
BEGIN
  SELECT RAISE(ABORT, 'business order document number is immutable');
END;
