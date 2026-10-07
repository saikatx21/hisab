-- Phase 2: payment allocations for split sale settlement.
--
-- A sale can still use the legacy `sales.payment_mode` column for one-mode
-- payments. This table records the exact settlement debits when a sale is
-- settled across multiple modes, without storing money as JSON or losing the
-- audit trail of each account movement.

CREATE TABLE IF NOT EXISTS sale_payments (
  id           INTEGER PRIMARY KEY AUTOINCREMENT,
  sale_ref     TEXT    NOT NULL REFERENCES sales(client_ref),
  payment_mode TEXT    NOT NULL,
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  UNIQUE (sale_ref, payment_mode)
);

CREATE INDEX IF NOT EXISTS sale_payments_sale_idx
  ON sale_payments (sale_ref);
