-- Purchase invoices need retry safety when a client loses the response.
-- Existing purchases keep NULL keys and remain untouched.
ALTER TABLE purchases ADD COLUMN client_ref TEXT;
ALTER TABLE purchases ADD COLUMN request_fingerprint TEXT;

CREATE UNIQUE INDEX purchases_company_client_ref_idx
  ON purchases(company_id, client_ref)
  WHERE client_ref IS NOT NULL;
