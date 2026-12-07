import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { chequeInstrumentInsert, validateChequeDetails } from '../src/cheques.js';

function fixture() {
  const db = new DatabaseSync(':memory:');
  db.exec("PRAGMA foreign_keys = ON; CREATE TABLE companies (id TEXT PRIMARY KEY); INSERT INTO companies VALUES ('a'), ('b');");
  db.exec(readFileSync(new URL('../migrations/0058_cheque_instruments.sql', import.meta.url), 'utf8'));
  return db;
}

test('cheque instrument schema is tenant-owned, source-idempotent and one-time clearable', () => {
  const db = fixture();
  const insert = db.prepare('INSERT INTO cheque_instruments (id, company_id, direction, source_type, source_ref, amount_paise, instrument_number_enc, instrument_last4, instrument_date) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)');
  insert.run('a1', 'a', 'received', 'sale', 'sale-a', 5000, 'v2:ciphertext', '1234', '2026-12-07');
  insert.run('b1', 'b', 'received', 'sale', 'sale-a', 5000, 'v2:ciphertext', '1234', '2026-12-07');
  assert.equal(db.prepare('SELECT COUNT(*) AS n FROM cheque_instruments WHERE company_id = ?').get('a').n, 1);
  assert.throws(() => insert.run('a2', 'a', 'received', 'sale', 'sale-a', 5000, 'v2:ciphertext', '1234', '2026-12-07'), /UNIQUE constraint/);
  assert.throws(() => insert.run('a3', 'a', 'received', 'sale', 'sale-b', 5000, 'v2:ciphertext', '12x4', '2026-12-07'), /CHECK constraint/);
  const clear = db.prepare('UPDATE cheque_instruments SET status = ?, cleared_on = ?, bank_account_id = ? WHERE id = ?');
  clear.run('cleared', '2026-12-08', 'bank-a', 'a1');
  assert.equal(db.prepare('SELECT status FROM cheque_instruments WHERE id = ?').get('a1').status, 'cleared');
  assert.throws(() => clear.run('cleared', '2026-12-09', 'bank-a', 'a1'), /one-time clearing/);
});

test('cheque instrument validation rejects malformed dates and metadata', () => {
  assert.deepEqual(validateChequeDetails({ instrument_number: '123456', instrument_date: '2026-12-07', bank_name: 'Bank' }), { instrumentNumber: '123456', instrumentLast4: '3456', instrumentDate: '2026-12-07', bankName: 'Bank' });
  for (const value of [null, {}, { instrument_number: '12AB', instrument_date: '2026-12-07' }, { instrument_number: '1', instrument_date: '2026-02-30' }, { instrument_number: '1', instrument_date: '07-12-2026' }, { instrument_number: '1', instrument_date: '2026-12-07', bank_name: 'x'.repeat(101) }]) assert.equal(validateChequeDetails(value), null);
});

test('cheque instrument writer encrypts numbers with tenant and record context', async () => {
  const captured = [];
  const db = { prepare(sql) { return { bind(...values) { captured.push({ sql, values }); return { sql, values }; } }; } };
  const key = btoa('12345678901234567890123456789012');
  const env = { ENVIRONMENT: 'test', FIELD_ENCRYPTION_KEY: key };
  const result = await chequeInstrumentInsert(db, env, { companyId: 'tenant-a', direction: 'received', sourceType: 'sale', sourceRef: 'sale-ref', amountPaise: 500, cheque: validateChequeDetails({ instrument_number: '123456', instrument_date: '2026-12-07' }), id: 'cheque-a' });
  assert.equal(result.id, 'cheque-a');
  assert.equal(captured.length, 1);
  assert.match(captured[0].values[7], /^v2:/);
  assert.equal(captured[0].values[7].includes('123456'), false);
  assert.equal(captured[0].values[8], '3456');
});

test('cheque settlement mode migration preserves prior expense and income rows', () => {
  const db = new DatabaseSync(':memory:');
  db.exec('PRAGMA foreign_keys = ON');
  db.exec('CREATE TABLE accounts (code TEXT PRIMARY KEY)');
  db.prepare('INSERT INTO accounts (code) VALUES (?)').run('exp:test');
  db.exec(readFileSync(new URL('../migrations/0043_expenses.sql', import.meta.url), 'utf8'));
  const categoryId = db.prepare(
    'INSERT INTO expense_categories (company_id, name, account_code) VALUES (?, ?, ?)'
  ).run('default', 'Existing expense', 'exp:test').lastInsertRowid;
  db.prepare('INSERT INTO expense_transactions (company_id, expense_category_id, amount_paise, mode, txn_date, client_ref, voucher_ref) VALUES (?, ?, ?, ?, ?, ?, ?)')
    .run('default', categoryId, 125, 'cash', '2026-12-01', 'old-expense', 'old-expense');
  db.prepare('INSERT INTO other_income_transactions (company_id, amount_paise, mode, txn_date, client_ref, voucher_ref) VALUES (?, ?, ?, ?, ?, ?)')
    .run('default', 225, 'bank', '2026-12-01', 'old-income', 'old-income');

  db.exec(readFileSync(new URL('../migrations/0059_cheque_expense_income_modes.sql', import.meta.url), 'utf8'));

  assert.equal(db.prepare('SELECT amount_paise FROM expense_transactions WHERE client_ref = ?').get('old-expense').amount_paise, 125);
  assert.equal(db.prepare('SELECT amount_paise FROM other_income_transactions WHERE client_ref = ?').get('old-income').amount_paise, 225);
  db.prepare('INSERT INTO expense_transactions (company_id, expense_category_id, amount_paise, mode, txn_date, client_ref, voucher_ref) VALUES (?, ?, ?, ?, ?, ?, ?)')
    .run('default', categoryId, 300, 'cheque', '2026-12-07', 'new-expense', 'new-expense');
  db.prepare('INSERT INTO other_income_transactions (company_id, amount_paise, mode, txn_date, client_ref, voucher_ref) VALUES (?, ?, ?, ?, ?, ?)')
    .run('default', 400, 'cheque', '2026-12-07', 'new-income', 'new-income');
  assert.equal(db.prepare('SELECT COUNT(*) AS n FROM expense_transactions WHERE mode = ?').get('cheque').n, 1);
  assert.equal(db.prepare('SELECT COUNT(*) AS n FROM other_income_transactions WHERE mode = ?').get('cheque').n, 1);
  db.close();
});

test('loan cheque migration backfills old settlement mode and preserves payment rows', () => {
  const db = new DatabaseSync(':memory:');
  db.exec('PRAGMA foreign_keys = ON');
  db.exec(readFileSync(new URL('../migrations/0042_loan_accounts.sql', import.meta.url), 'utf8'));
  db.exec('CREATE TABLE vouchers (id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, type TEXT NOT NULL, ref TEXT NOT NULL)');
  db.exec('CREATE TABLE voucher_lines (id INTEGER PRIMARY KEY, voucher_id INTEGER NOT NULL, account_code TEXT NOT NULL, debit_paise INTEGER NOT NULL)');
  db.prepare('INSERT INTO loan_accounts (id, company_id, lender_name, principal_paise, annual_rate_bps, tenure_months, started_on, outstanding_principal_paise, client_ref, voucher_ref) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)')
    .run('loan-a', 'default', 'Lender A', 1000, 0, 10, '2026-12-01', 1000, 'loan-a', 'loan-a');
  db.prepare('INSERT INTO vouchers (id, company_id, type, ref) VALUES (?, ?, ?, ?)').run(1, 'default', 'loan_disbursement', 'loan-a');
  db.prepare('INSERT INTO voucher_lines (id, voucher_id, account_code, debit_paise) VALUES (?, ?, ?, ?)').run(1, 1, '1000', 1000);
  db.prepare('INSERT INTO loan_transactions (company_id, loan_account_id, amount_paise, principal_paise, interest_paise, mode, txn_date, client_ref, voucher_ref) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)')
    .run('default', 'loan-a', 100, 100, 0, 'cash', '2026-12-02', 'old-payment', 'old-payment');

  db.exec(readFileSync(new URL('../migrations/0060_cheque_loan_modes.sql', import.meta.url), 'utf8'));

  assert.equal(db.prepare('SELECT disbursement_mode FROM loan_accounts WHERE id = ?').get('loan-a').disbursement_mode, 'cash');
  assert.equal(db.prepare('SELECT mode FROM loan_transactions WHERE client_ref = ?').get('old-payment').mode, 'cash');
  db.prepare('INSERT INTO loan_transactions (company_id, loan_account_id, amount_paise, principal_paise, interest_paise, mode, txn_date, client_ref, voucher_ref) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)')
    .run('default', 'loan-a', 200, 200, 0, 'cheque', '2026-12-03', 'new-payment', 'new-payment');
  assert.equal(db.prepare('SELECT mode FROM loan_transactions WHERE client_ref = ?').get('new-payment').mode, 'cheque');
  db.close();
});
