-- Chart-of-accounts reservation for the Vyapar-parity subsystems: banking,
-- expenses/other income, TDS-on-payments/TCS, loans, fixed assets.
--
-- Seeded now so later slices can post against stable codes without a schema
-- change each time. Nothing posts to any of these accounts in this migration
-- — same convention as 0011/0019.
--
-- Names follow Indian accounting convention, matching 0002's existing rule.
INSERT OR IGNORE INTO accounts (code, name, type) VALUES
  ('1400', 'Fixed Assets',               'asset'),
  -- Contra-asset: netted against 1400 on the balance sheet, never shown as a
  -- positive asset balance on its own.
  ('1410', 'Accumulated Depreciation',   'asset'),
  ('2200', 'Loans Payable',              'liability'),
  -- TDS Hisab deducts when PAYING a vendor — the mirror of 1330 TDS
  -- Receivable (client-deducted TDS on money Hisab is OWED). Both exist
  -- because a business is both a payer and a payee of TDS.
  ('2300', 'TDS Payable',                'liability'),
  -- TCS Hisab collects from a buyer under s.206C; remitted to the
  -- government, so a liability, not income, same reasoning as Output GST.
  ('2310', 'TCS Payable',                'liability'),
  ('4200', 'Other Income',               'income'),
  ('5200', 'Depreciation Expense',       'expense'),
  ('5300', 'Interest Expense',           'expense'),
  -- Parent for user-named expense categories (migration for the Expenses
  -- slice creates child accounts under this via accounts.parent_code —
  -- never a fixed hardcoded category list).
  ('5400', 'Operating Expenses',         'expense');
