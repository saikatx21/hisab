-- Phase 6: link credit sales to a customer party.
--
-- Additive. Resolves the party-ledger limitation that invoices were not visible
-- in a party's ledger (only the opening balance and manual receipts/payments
-- were). A credit sale to a named customer increases that customer's
-- receivable, so it must appear in their ledger and age by its own date.
--
-- Design choice: rather than widen the party_transactions.kind CHECK (which in
-- SQLite needs a full table rebuild), invoice attribution lives in its OWN
-- additive table, party_invoices. The party ledger reads both tables. This
-- keeps the migration purely additive and touches no existing CHECK.
--
-- This migration posts NOTHING and changes NO sale journal. The sale already
-- posts Dr Sundry Debtors for a credit sale; party_invoices only ATTRIBUTES
-- that already-posted receivable to a party. It does NOT touch draft 0006.

-- One row per credit sale attributed to a customer. amount_paise is the invoice
-- total that landed in Sundry Debtors. sale_ref ties back to the sale
-- (sales.client_ref) and is the idempotency key: the sale row and this row are
-- written in the same batch, so a retried sale cannot double-attribute.
CREATE TABLE IF NOT EXISTS party_invoices (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL DEFAULT 'default',
  party_id      INTEGER NOT NULL REFERENCES parties(id),
  sale_ref      TEXT    NOT NULL,
  amount_paise  INTEGER NOT NULL CHECK (amount_paise > 0),
  invoice_date  TEXT    NOT NULL,
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- A sale is attributed at most once (per company). Same guard as the sale's own
-- idempotency, so a replayed sale collides here too.
CREATE UNIQUE INDEX IF NOT EXISTS idx_party_invoices_company_saleref
  ON party_invoices (company_id, sale_ref);

CREATE INDEX IF NOT EXISTS idx_party_invoices_party_date
  ON party_invoices (company_id, party_id, invoice_date);
