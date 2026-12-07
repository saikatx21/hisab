-- Reserve ledger accounts for cheque instruments posted before bank clearance.
INSERT OR IGNORE INTO accounts (code, name, type) VALUES
  ('1020', 'Cheques in Hand', 'asset'),
  ('2040', 'Cheques Issued', 'liability');
