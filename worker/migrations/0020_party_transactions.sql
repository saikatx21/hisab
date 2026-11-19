-- Phase 6: party receipts & payments (the party "debit/credit" transactions).
--
-- Additive. Records money received from a customer or paid to a supplier,
-- settling against that party's Sundry Debtors / Sundry Creditors balance. Each
-- row is linked to the balanced voucher that the ledger service posts for it.
--
-- This migration posts NOTHING by itself. The journal entry is posted at
-- RUNTIME by POST /parties/:id/receipts and POST /parties/:id/payments, in the
-- same D1 batch that inserts the party_transactions row. It does NOT touch the
-- forbidden draft migration 0006.
--
-- Design notes:
--   * company_id from day one (matches parties/auth), scoping every query.
--   * party_id FKs the parties table (migration 0019).
--   * kind is receipt|payment. A receipt is money IN from a customer; a payment
--     is money OUT to a supplier. The route enforces that a receipt targets a
--     customer and a payment a supplier.
--   * mode is the settlement account family (cash|bank|upi|card), mapped to
--     Cash/Bank by the ledger service. 'credit' is intentionally NOT allowed:
--     a receipt/payment is real money moving, not another receivable/payable.
--   * amount_paise is a positive integer (never float).
--   * client_ref is the idempotency key (per company), so an offline retry
--     cannot post the same receipt twice.
--   * voucher_ref ties the row to its posted voucher (type party_receipt /
--     party_payment, ref = client_ref), for audit and the ledger report.

CREATE TABLE IF NOT EXISTS party_transactions (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL DEFAULT 'default',
  party_id      INTEGER NOT NULL REFERENCES parties(id),
  kind          TEXT    NOT NULL CHECK (kind IN ('receipt', 'payment')),
  mode          TEXT    NOT NULL CHECK (mode IN ('cash', 'bank', 'upi', 'card')),
  amount_paise  INTEGER NOT NULL CHECK (amount_paise > 0),
  txn_date      TEXT    NOT NULL,
  narration     TEXT    NOT NULL DEFAULT '',
  client_ref    TEXT    NOT NULL,
  voucher_ref   TEXT    NOT NULL,
  actor_id      TEXT,
  business_date TEXT,
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Idempotency: a client_ref is unique within a company, so a retried receipt or
-- payment collides instead of double-posting.
CREATE UNIQUE INDEX IF NOT EXISTS idx_party_txn_company_clientref
  ON party_transactions (company_id, client_ref);

-- The ledger report walks a party's transactions in date order.
CREATE INDEX IF NOT EXISTS idx_party_txn_party_date
  ON party_transactions (company_id, party_id, txn_date);
