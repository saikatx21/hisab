-- Add the Tally-compatible default group hierarchy used by the chart editor.
-- These rows are groups, not posting ledgers; custom ledgers are created under them.
ALTER TABLE accounts ADD COLUMN is_group INTEGER NOT NULL DEFAULT 0
  CHECK (is_group IN (0, 1));

INSERT INTO accounts (code, name, type, parent_code, is_group) VALUES
  ('2490', 'Branch / Divisions',       'liability', NULL, 1),
  ('3300', 'Capital Account',          'equity',    NULL, 1),
  ('1500', 'Current Assets',           'asset',     NULL, 1),
  ('2400', 'Current Liabilities',      'liability', NULL, 1),
  ('1510', 'Fixed Assets',             'asset',     NULL, 1),
  ('1520', 'Investments',              'asset',     NULL, 1),
  ('2410', 'Loans (Liability)',        'liability', NULL, 1),
  ('1530', 'Misc. Expenses (ASSET)',   'asset',     NULL, 1),
  ('2420', 'Suspense A/c',             'liability', NULL, 1),
  ('5500', 'Direct Expenses',          'expense',   NULL, 1),
  ('4300', 'Direct Incomes',           'income',    NULL, 1),
  ('5510', 'Indirect Expenses',        'expense',   NULL, 1),
  ('4310', 'Indirect Incomes',         'income',    NULL, 1),
  ('5520', 'Purchase Accounts',        'expense',   NULL, 1),
  ('4320', 'Sales Accounts',           'income',    NULL, 1),
  ('3310', 'Reserves & Surplus',       'equity',    '3300', 1),
  ('2430', 'Bank OD A/c',              'liability', '2410', 1),
  ('2440', 'Secured Loans',            'liability', '2410', 1),
  ('2450', 'Unsecured Loans',          'liability', '2410', 1),
  ('2460', 'Duties & Taxes',           'liability', '2400', 1),
  ('2470', 'Provisions',               'liability', '2400', 1),
  ('2480', 'Sundry Creditors',         'liability', '2400', 1),
  ('1540', 'Bank Accounts',            'asset',     '1500', 1),
  ('1550', 'Cash-in-Hand',             'asset',     '1500', 1),
  ('1560', 'Deposits (Asset)',         'asset',     '1500', 1),
  ('1570', 'Loans & Advances (Asset)', 'asset',     '1500', 1),
  ('1580', 'Stock-in-Hand',            'asset',     '1500', 1),
  ('1590', 'Sundry Debtors',           'asset',     '1500', 1);

CREATE INDEX accounts_group_parent_idx ON accounts(is_group, parent_code, code);
