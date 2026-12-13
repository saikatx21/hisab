-- Optional non-posting details that travel with an offline sale and its bill.
-- Monetary totals, GST, stock valuation and vouchers remain unchanged.
CREATE TABLE IF NOT EXISTS sale_document_details (
  company_id TEXT NOT NULL,
  sale_ref TEXT NOT NULL,
  customer_po_number TEXT,
  payment_terms_days INTEGER CHECK (payment_terms_days IS NULL OR payment_terms_days >= 0),
  due_date TEXT,
  additional_details TEXT,
  transportation_details TEXT,
  PRIMARY KEY (company_id, sale_ref),
  FOREIGN KEY (sale_ref) REFERENCES sales(client_ref) ON DELETE CASCADE
);
