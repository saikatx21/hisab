-- Store the separately posted settlement discount on immutable party vouchers.
-- Existing party transactions retain discount_paise = 0.
ALTER TABLE party_transactions
  ADD COLUMN discount_paise INTEGER NOT NULL DEFAULT 0
  CHECK (discount_paise >= 0 AND discount_paise < amount_paise);

-- Settlement discounts are separate from supply revenue and GST. These
-- accounts are used only by the ledger posting builder for party settlement.
INSERT OR IGNORE INTO accounts (code, name, type) VALUES
  ('4220', 'Discount Received', 'income'),
  ('5220', 'Discount Allowed', 'expense');
