-- Store the externally issued e-way bill number as invoice metadata only.
-- This does not decide whether an e-way bill is legally required or calculate tax.
ALTER TABLE sale_document_details ADD COLUMN eway_bill_number TEXT;
