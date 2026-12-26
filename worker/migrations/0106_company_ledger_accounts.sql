-- Company-created chart accounts inherit the nature of an existing chart head.
-- Seeded accounts remain global (company_id NULL); custom accounts are tenant scoped.
ALTER TABLE accounts ADD COLUMN company_id TEXT;

CREATE INDEX accounts_company_scope_idx ON accounts(company_id, code);
CREATE UNIQUE INDEX accounts_company_name_unique_idx
  ON accounts(company_id, lower(name))
  WHERE company_id IS NOT NULL;

CREATE TRIGGER company_ledger_account_parent_scope_insert
BEFORE INSERT ON accounts
WHEN NEW.company_id IS NOT NULL
 AND NEW.parent_code IS NOT NULL
 AND NOT EXISTS (
   SELECT 1 FROM accounts parent
    WHERE parent.code = NEW.parent_code
      AND (parent.company_id IS NULL OR parent.company_id = NEW.company_id)
 )
BEGIN
  SELECT RAISE(ABORT, 'ledger account parent belongs to another company or does not exist');
END;

CREATE TRIGGER company_ledger_account_parent_scope_update
BEFORE UPDATE OF company_id, parent_code ON accounts
WHEN NEW.company_id IS NOT NULL
 AND NEW.parent_code IS NOT NULL
 AND NOT EXISTS (
   SELECT 1 FROM accounts parent
    WHERE parent.code = NEW.parent_code
      AND (parent.company_id IS NULL OR parent.company_id = NEW.company_id)
 )
BEGIN
  SELECT RAISE(ABORT, 'ledger account parent belongs to another company or does not exist');
END;
