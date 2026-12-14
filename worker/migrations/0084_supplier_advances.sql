-- Supplier payments left unapplied to purchase invoices are advances (asset),
-- not a debit balance hidden inside the Creditors control account.
INSERT OR IGNORE INTO accounts (code, name, type)
VALUES ('1120', 'Supplier Advances', 'asset');
