-- Preserve the original settlement mode on each fixed-asset purchase.
-- Existing assets retain an explicit legacy marker because their old mode was
-- not stored and must not be inferred from current balances.
ALTER TABLE fixed_assets ADD COLUMN purchase_mode TEXT NOT NULL DEFAULT 'legacy'
  CHECK (purchase_mode IN ('legacy', 'cash', 'bank', 'cheque'));
