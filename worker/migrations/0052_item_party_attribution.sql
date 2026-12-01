-- Persist explicit party attribution on item-bearing documents for item-by-party reports.
-- No journal entry, amount, stock quantity or valuation is changed.
ALTER TABLE sales ADD COLUMN party_id INTEGER REFERENCES parties(id);
ALTER TABLE purchases ADD COLUMN party_id INTEGER REFERENCES parties(id);

-- Existing credit sales already carry an authoritative party link. Reuse it;
-- do not guess historical purchase parties from editable supplier-name text.
UPDATE sales
   SET party_id = (
     SELECT pi.party_id FROM party_invoices pi
      WHERE pi.company_id = sales.company_id AND pi.sale_ref = sales.client_ref
   )
 WHERE party_id IS NULL
   AND EXISTS (
     SELECT 1 FROM party_invoices pi
      WHERE pi.company_id = sales.company_id AND pi.sale_ref = sales.client_ref
   );

CREATE INDEX IF NOT EXISTS sales_company_party_date_idx
  ON sales (company_id, party_id, sold_at);
CREATE INDEX IF NOT EXISTS purchases_company_party_date_idx
  ON purchases (company_id, party_id, invoice_date);
