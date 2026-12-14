-- Persist user-confirmed invoice settlement links beside immutable party
-- receipts/payments. Legacy rows and callers retain automatic FIFO behavior.
ALTER TABLE party_transactions
  ADD COLUMN allocation_mode TEXT NOT NULL DEFAULT 'fifo'
  CHECK (allocation_mode IN ('fifo', 'manual'));

CREATE TABLE party_transaction_allocations (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  client_ref TEXT NOT NULL,
  document_kind TEXT NOT NULL CHECK (document_kind IN ('sale_invoice', 'purchase_invoice')),
  document_ref TEXT NOT NULL,
  amount_paise INTEGER NOT NULL CHECK (amount_paise > 0),
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (company_id, client_ref, document_kind, document_ref),
  FOREIGN KEY (company_id, client_ref)
    REFERENCES party_transactions(company_id, client_ref) ON DELETE CASCADE
);

CREATE INDEX party_transaction_allocations_document_idx
  ON party_transaction_allocations(company_id, document_kind, document_ref);

CREATE TRIGGER party_transaction_allocation_validate
BEFORE INSERT ON party_transaction_allocations
BEGIN
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1
    FROM party_transactions t
    JOIN parties party ON party.id = t.party_id AND party.company_id = t.company_id
    WHERE t.company_id = NEW.company_id AND t.client_ref = NEW.client_ref
      AND t.allocation_mode = 'manual'
      AND ((NEW.document_kind = 'sale_invoice' AND t.kind = 'receipt' AND party.party_type = 'customer'
            AND EXISTS (SELECT 1 FROM party_invoices pi WHERE pi.company_id = t.company_id
              AND pi.party_id = t.party_id AND pi.sale_ref = NEW.document_ref AND pi.invoice_date <= t.txn_date))
        OR (NEW.document_kind = 'purchase_invoice' AND t.kind = 'payment' AND party.party_type = 'supplier'
            AND EXISTS (SELECT 1 FROM purchases p WHERE p.company_id = t.company_id
              AND p.party_id = t.party_id AND CAST(p.id AS TEXT) = NEW.document_ref
              AND p.payment_mode = 'credit' AND p.invoice_date <= t.txn_date)))
  ) THEN RAISE(ABORT, 'party allocation does not match the transaction party and document') END;

  SELECT CASE WHEN (
    SELECT COALESCE(SUM(a.amount_paise), 0) + NEW.amount_paise
    FROM party_transaction_allocations a
    WHERE a.company_id = NEW.company_id AND a.client_ref = NEW.client_ref
  ) > (
    SELECT t.amount_paise FROM party_transactions t
    WHERE t.company_id = NEW.company_id AND t.client_ref = NEW.client_ref
  ) THEN RAISE(ABORT, 'party allocations exceed transaction amount') END;

  SELECT CASE WHEN (
    SELECT COALESCE(SUM(a.amount_paise), 0) + NEW.amount_paise
    FROM party_transaction_allocations a
    WHERE a.company_id = NEW.company_id AND a.document_kind = NEW.document_kind
      AND a.document_ref = NEW.document_ref
  ) > CASE NEW.document_kind
      WHEN 'sale_invoice' THEN (
        SELECT MAX(pi.amount_paise - COALESCE((SELECT SUM(cn.total_paise)
          FROM credit_notes cn WHERE cn.company_id = pi.company_id AND cn.sale_ref = pi.sale_ref
            AND cn.refund_mode = 'credit'), 0))
        FROM party_invoices pi WHERE pi.company_id = NEW.company_id AND pi.sale_ref = NEW.document_ref
      )
      ELSE (
        SELECT MAX(p.total_paise - COALESCE((SELECT SUM(dn.total_paise)
          FROM purchase_debit_notes dn WHERE dn.company_id = p.company_id AND dn.purchase_id = p.id), 0))
        FROM purchases p WHERE p.company_id = NEW.company_id AND CAST(p.id AS TEXT) = NEW.document_ref
      )
    END
    THEN RAISE(ABORT, 'party allocations exceed document balance') END;
END;

CREATE TRIGGER party_transaction_allocation_no_update
BEFORE UPDATE ON party_transaction_allocations
BEGIN
  SELECT RAISE(ABORT, 'party transaction allocations are immutable');
END;

CREATE TRIGGER party_transaction_allocation_no_delete
BEFORE DELETE ON party_transaction_allocations
WHEN NOT EXISTS (SELECT 1 FROM company_purge_permits p WHERE p.company_ref = OLD.company_id)
BEGIN
  SELECT RAISE(ABORT, 'party transaction allocations are immutable');
END;

CREATE TRIGGER party_transaction_allocation_mode_immutable
BEFORE UPDATE OF allocation_mode ON party_transactions
WHEN NEW.allocation_mode IS NOT OLD.allocation_mode
BEGIN
  SELECT RAISE(ABORT, 'party transaction allocation mode is immutable');
END;
