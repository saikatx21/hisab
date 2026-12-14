-- Store the public Payment-In document number beside the party receipt.
-- Existing receipts remain unchanged and unnumbered; only new receipt posts
-- receive a number, in the same transaction as the voucher and receipt row.
ALTER TABLE party_transactions ADD COLUMN payment_in_no TEXT;

CREATE UNIQUE INDEX idx_party_transactions_company_payment_in_no
  ON party_transactions (company_id, payment_in_no)
  WHERE payment_in_no IS NOT NULL;

CREATE TRIGGER party_transaction_payment_in_no_immutable
BEFORE UPDATE OF payment_in_no ON party_transactions
WHEN NEW.payment_in_no IS NOT OLD.payment_in_no
BEGIN
  SELECT RAISE(ABORT, 'Payment-In number is immutable');
END;
