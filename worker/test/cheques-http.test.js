import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const migrations = ['0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql', '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql', '0008_supplier_returns.sql', '0009_service_rate_cards.sql', '0019_parties.sql', '0020_party_transactions.sql', '0021_party_invoices.sql', '0022_stock_adjustments.sql', '0023_party_groups.sql', '0024_companies.sql', '0025_core_catalog_company_scope.sql', '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql', '0039_new_ledger_accounts.sql', '0040_locations.sql', '0041_bank_accounts.sql', '0042_loan_accounts.sql', '0043_expenses.sql', '0044_fixed_assets.sql', '0049_import_template_fields.sql', '0050_quantity_milliunits.sql', '0051_stock_adjustment_quantity_milli.sql', '0052_item_party_attribution.sql', '0054_sale_payment_bank_account.sql', '0057_cheque_accounts.sql', '0058_cheque_instruments.sql', '0059_cheque_expense_income_modes.sql', '0060_cheque_loan_modes.sql', '0061_cheque_party_transaction_mode.sql', '0062_fixed_asset_cheque_mode.sql', '0066_expense_item_attribution.sql', '0067_other_income_item_attribution.sql', '0068_other_income_category_attribution.sql', '0070_purchase_idempotency.sql', '0071_sale_document_details.sql', '0072_sale_eway_bill_number.sql', '0073_sale_line_display_and_discount.sql'].map(name => readFileSync(new URL('../migrations/' + name, import.meta.url), 'utf8'));

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  sqlite.exec(readFileSync(new URL('../migrations/0081_party_receipt_numbering.sql', import.meta.url), 'utf8'));
  sqlite.exec(readFileSync(new URL('../migrations/0082_party_transaction_allocations.sql', import.meta.url), 'utf8'));
  sqlite.exec(readFileSync(new URL('../migrations/0083_party_settlement_discounts.sql', import.meta.url), 'utf8'));
  sqlite.exec('CREATE TABLE audit_log (id INTEGER PRIMARY KEY AUTOINCREMENT, company_id TEXT, actor_user_id TEXT, action TEXT, entity_type TEXT, entity_id TEXT, detail TEXT, created_at TEXT DEFAULT CURRENT_TIMESTAMP)');
  sqlite.prepare('INSERT INTO companies (id, code, legal_name) VALUES (?, ?, ?)').run('company-b', 'company-b', 'Other company');
  const statement = (sql, params = []) => ({ bind: (...values) => statement(sql, values), async all() { return { results: sqlite.prepare(sql).all(...params) }; }, async first() { return sqlite.prepare(sql).get(...params) ?? null; }, async run() { return sqlite.prepare(sql).run(...params); } });
  const DB = { prepare: sql => statement(sql), async batch(statements) { sqlite.exec('BEGIN'); try { const out = []; for (const item of statements) out.push(await item.run()); sqlite.exec('COMMIT'); return out; } catch (err) { sqlite.exec('ROLLBACK'); throw err; } } };
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: 'test-token', POS_ADMIN_TOKEN: 'admin-token-x', ENVIRONMENT: 'test' };
  const call = (path, body, method = 'GET', companyId = 'default') => {
    env.COMPANY_ID = companyId;
    const headers = new Headers({ Authorization: 'Bearer admin-token-x' });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request('https://worker.test' + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) }), env);
  };
  const teardown = () => sqlite.close(); t.after(teardown);
  return { sqlite, call };
}

test('sale cheque metadata is validated, encrypted and committed with the ledger voucher', async t => {
  const f = fixture(t);
  const item = await f.call('/items', { id: 'cheque-service', name: 'Cheque Service', kind: 'service', price: 500, gst_rate_bps: 0, tax_code: '998311', unit: 'NA', price_mode: 'exclusive' }, 'POST');
  assert.equal(item.status, 201, await item.text());
  const bad = await f.call('/sales', { client_ref: 'bad-cheque-sale', total: 500, items: [{ id: 'cheque-service', qty: 1 }], payment_mode: 'cheque' }, 'POST');
  assert.equal(bad.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM sales WHERE client_ref = ?').get('bad-cheque-sale').n, 0);
  const saleRef = 'cheque-sale-123';
  const sale = await f.call('/sales', { client_ref: saleRef, total: 500, items: [{ id: 'cheque-service', qty: 1 }], payment_mode: 'cheque', cheque: { instrument_number: '654321', instrument_date: '2026-12-07', bank_name: 'Test Bank' } }, 'POST');
  assert.equal(sale.status, 201, await sale.text());
  const row = f.sqlite.prepare('SELECT company_id, direction, amount_paise, instrument_number_enc, instrument_last4 FROM cheque_instruments WHERE source_type = ? AND source_ref = ?').get('sale', saleRef);
  assert.equal(row.company_id, 'default');
  assert.equal(row.direction, 'received');
  assert.equal(row.amount_paise, 500);
  assert.match(row.instrument_number_enc, /^v2:/);
  assert.equal(row.instrument_number_enc.includes('654321'), false);
  assert.equal(row.instrument_last4, '4321');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM sale_payments WHERE sale_ref = ? AND payment_mode = ?').get(saleRef, 'cheque').n, 1);
  const debit = f.sqlite.prepare('SELECT debit_paise FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = ? AND v.ref = ? AND vl.account_code = ?').get('sale', saleRef, '1020');
  assert.equal(debit.debit_paise, 500);
});
test('purchase cheque is stored as an issued instrument in the same company transaction', async t => {
  const f = fixture(t);
  const invalid = await f.call('/purchases', {
    supplier_name: 'Supplier', supplier_inv_no: 'PUR-CHEQUE-BAD',
    payment_mode: 'cheque',
    lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 100, gst_rate_bps: 0, tax_paise: 0 }],
  }, 'POST');
  assert.equal(invalid.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM purchases WHERE supplier_inv_no = ?').get('PUR-CHEQUE-BAD').n, 0);

  const response = await f.call('/purchases', {
    supplier_name: 'Supplier', supplier_inv_no: 'PUR-CHEQUE-1',
    payment_mode: 'cheque',
    cheque: { instrument_number: '908172', instrument_date: '2026-12-07', bank_name: 'Issuer Bank' },
    lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 100, gst_rate_bps: 0, tax_paise: 0 }],
  }, 'POST');
  assert.equal(response.status, 201, await response.text());
  const purchaseId = f.sqlite.prepare('SELECT id FROM purchases WHERE supplier_inv_no = ?').get('PUR-CHEQUE-1').id;
  const instrument = f.sqlite.prepare('SELECT company_id, direction, source_ref, amount_paise, instrument_number_enc, instrument_last4 FROM cheque_instruments WHERE source_type = ?').get('purchase');
  assert.equal(instrument.company_id, 'default');
  assert.equal(instrument.direction, 'issued');
  assert.equal(instrument.source_ref, String(purchaseId));
  assert.equal(instrument.amount_paise, 100);
  const chequeCredit = f.sqlite.prepare('SELECT credit_paise FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = ? AND v.ref = ? AND vl.account_code = ?').get('purchase', 'Supplier:PUR-CHEQUE-1', '2040');
  assert.equal(chequeCredit.credit_paise, 100);
  assert.equal(instrument.instrument_number_enc.includes('908172'), false);
  assert.equal(instrument.instrument_last4, '8172');
});
test('party cheque receipts and payments store the instrument with the double-entry voucher', async t => {
  const f = fixture(t);
  const customer = f.sqlite.prepare(
    'INSERT INTO parties (company_id, code, name, party_type) VALUES (?, ?, ?, ?)'
  ).run('default', 'CHEQUE-C', 'Cheque Customer', 'customer').lastInsertRowid;
  const supplier = f.sqlite.prepare(
    'INSERT INTO parties (company_id, code, name, party_type) VALUES (?, ?, ?, ?)'
  ).run('default', 'CHEQUE-S', 'Cheque Supplier', 'supplier').lastInsertRowid;
  const missing = await f.call('/parties/' + customer + '/receipts', {
    mode: 'cheque', amount_paise: 250, client_ref: 'party-cheque-missing', txn_date: '2026-12-07',
  }, 'POST');
  assert.equal(missing.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM party_transactions WHERE client_ref = ?').get('party-cheque-missing').n, 0);
  const details = { instrument_number: '112233', instrument_date: '2026-12-07', bank_name: 'Party Bank' };
  for (const [kind, party, ref] of [['receipts', customer, 'party-cheque-in'], ['payments', supplier, 'party-cheque-out']]) {
    const response = await f.call('/parties/' + party + '/' + kind, {
      mode: 'cheque', amount_paise: 250, client_ref: ref, txn_date: '2026-12-07',
      cheque: { ...details, instrument_number: kind === 'receipts' ? '112233' : '445566' },
    }, 'POST');
    assert.equal(response.status, 201, await response.text());
  }
  const changedMode = await f.call('/parties/' + customer + '/receipts', {
    mode: 'cash', amount_paise: 250, client_ref: 'party-cheque-in', txn_date: '2026-12-07',
  }, 'POST');
  assert.equal(changedMode.status, 409);
  const received = f.sqlite.prepare('SELECT direction, amount_paise, instrument_last4 FROM cheque_instruments WHERE source_ref = ?').get('party-cheque-in');
  const issued = f.sqlite.prepare('SELECT direction, amount_paise, instrument_last4 FROM cheque_instruments WHERE source_ref = ?').get('party-cheque-out');
  assert.equal(received.direction, 'received');
  assert.equal(received.amount_paise, 250);
  assert.equal(received.instrument_last4, '2233');
  assert.equal(issued.direction, 'issued');
  assert.equal(issued.amount_paise, 250);
  assert.equal(issued.instrument_last4, '5566');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers WHERE ref IN (?, ?)').get('party-cheque-in', 'party-cheque-out').n, 2);
});
test('expense and other income cheque rows use issue and receipt directions', async t => {
  const f = fixture(t);
  const categoryResponse = await f.call('/expense-categories', { name: 'Cheque Expense' }, 'POST');
  assert.equal(categoryResponse.status, 201, await categoryResponse.text());
  const category = f.sqlite.prepare('SELECT id FROM expense_categories WHERE name = ?').get('Cheque Expense');
  const details = { instrument_number: '887766', instrument_date: '2026-12-07', bank_name: 'Business Bank' };
  const expense = await f.call('/expense-categories/' + category.id + '/transactions', {
    mode: 'cheque', amount_paise: 700, client_ref: 'cheque-expense-1', txn_date: '2026-12-07',
    cheque: details,
  }, 'POST');
  assert.equal(expense.status, 201, await expense.text());
  const income = await f.call('/other-income', {
    mode: 'cheque', amount_paise: 900, client_ref: 'cheque-income-1', txn_date: '2026-12-07',
    cheque: { ...details, instrument_number: '554433' },
  }, 'POST');
  assert.equal(income.status, 201, await income.text());
  const issued = f.sqlite.prepare('SELECT direction, amount_paise FROM cheque_instruments WHERE source_type = ? AND source_ref = ?').get('expense', 'cheque-expense-1');
  const received = f.sqlite.prepare('SELECT direction, amount_paise FROM cheque_instruments WHERE source_type = ? AND source_ref = ?').get('other_income', 'cheque-income-1');
  assert.equal(issued.direction, 'issued');
  assert.equal(issued.amount_paise, 700);
  assert.equal(received.direction, 'received');
  assert.equal(received.amount_paise, 900);
  const credit = f.sqlite.prepare('SELECT credit_paise FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = ? AND v.ref = ? AND vl.account_code = ?').get('expense', 'cheque-expense-1', '2040');
  const debit = f.sqlite.prepare('SELECT debit_paise FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = ? AND v.ref = ? AND vl.account_code = ?').get('other_income', 'cheque-income-1', '1020');
  assert.equal(credit.credit_paise, 700);
  assert.equal(debit.debit_paise, 900);
});
test('loan cheque disbursement and repayment are recorded in opposite directions', async t => {
  const f = fixture(t);
  const bad = await f.call('/loan-accounts', {
    lender_name: 'Cheque Lender', principal_paise: 1000, annual_rate_bps: 0,
    tenure_months: 10, mode: 'cheque', client_ref: 'loan-cheque-missing',
  }, 'POST');
  assert.equal(bad.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM loan_accounts WHERE client_ref = ?').get('loan-cheque-missing').n, 0);

  const disbursed = await f.call('/loan-accounts', {
    lender_name: 'Cheque Lender', principal_paise: 1000, annual_rate_bps: 0,
    tenure_months: 10, mode: 'cheque', client_ref: 'loan-cheque-in',
    started_on: '2026-12-07',
    cheque: { instrument_number: '998877', instrument_date: '2026-12-07', bank_name: 'Lender Bank' },
  }, 'POST');
  assert.equal(disbursed.status, 201, await disbursed.text());
  const loan = f.sqlite.prepare('SELECT id, disbursement_mode FROM loan_accounts WHERE client_ref = ?').get('loan-cheque-in');
  assert.equal(loan.disbursement_mode, 'cheque');
  const receipt = f.sqlite.prepare('SELECT direction, amount_paise, instrument_last4 FROM cheque_instruments WHERE source_type = ? AND source_ref = ?').get('loan_disbursement', 'loan-cheque-in');
  assert.equal(receipt.direction, 'received');
  assert.equal(receipt.amount_paise, 1000);
  assert.equal(receipt.instrument_last4, '8877');
  const receiptLine = f.sqlite.prepare('SELECT debit_paise FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = ? AND v.ref = ? AND vl.account_code = ?').get('loan_disbursement', 'loan-cheque-in', '1020');
  assert.equal(receiptLine.debit_paise, 1000);

  const payment = await f.call('/loan-accounts/' + loan.id + '/payments', {
    amount_paise: 200, mode: 'cheque', client_ref: 'loan-cheque-out',
    txn_date: '2026-12-08',
    cheque: { instrument_number: '332211', instrument_date: '2026-12-08', bank_name: 'Issuer Bank' },
  }, 'POST');
  assert.equal(payment.status, 201, await payment.text());
  const issued = f.sqlite.prepare('SELECT direction, amount_paise, instrument_last4 FROM cheque_instruments WHERE source_type = ? AND source_ref = ?').get('loan_payment', 'loan-cheque-out');
  assert.equal(issued.direction, 'issued');
  assert.equal(issued.amount_paise, 200);
  assert.equal(issued.instrument_last4, '2211');
  const paymentLine = f.sqlite.prepare('SELECT credit_paise FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = ? AND v.ref = ? AND vl.account_code = ?').get('loan_payment', 'loan-cheque-out', '2040');
  assert.equal(paymentLine.credit_paise, 200);
  assert.equal(f.sqlite.prepare('SELECT outstanding_principal_paise FROM loan_accounts WHERE id = ?').get(loan.id).outstanding_principal_paise, 800);
  const changedMode = await f.call('/loan-accounts/' + loan.id + '/payments', {
    amount_paise: 200, mode: 'cash', client_ref: 'loan-cheque-out', txn_date: '2026-12-08',
  }, 'POST');
  assert.equal(changedMode.status, 409);
});

test('fixed-asset cheque purchase records an issued instrument and cheque account posting', async t => {
  const f = fixture(t);
  const missing = await f.call('/fixed-assets', {
    asset_name: 'Cheque Asset', category: 'Equipment', cost_paise: 2500,
    useful_life_years: 5, purchased_on: '2026-12-07', mode: 'cheque', client_ref: 'asset-cheque-missing',
  }, 'POST');
  assert.equal(missing.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM fixed_assets').get().n, 0);
  const response = await f.call('/fixed-assets', {
    asset_name: 'Cheque Asset', category: 'Equipment', cost_paise: 2500,
    useful_life_years: 5, purchased_on: '2026-12-07', mode: 'cheque', client_ref: 'asset-cheque-1',
    cheque: { instrument_number: '123456', instrument_date: '2026-12-07', bank_name: 'Asset Bank' },
  }, 'POST');
  assert.equal(response.status, 201, await response.text());
  const asset = f.sqlite.prepare('SELECT purchase_mode FROM fixed_assets WHERE client_ref = ?').get('asset-cheque-1');
  assert.equal(asset.purchase_mode, 'cheque');
  const instrument = f.sqlite.prepare("SELECT direction, amount_paise, instrument_last4 FROM cheque_instruments WHERE source_type = 'fixed_asset' AND source_ref = ?").get('asset-cheque-1');
  assert.deepEqual({ ...instrument }, { direction: 'issued', amount_paise: 2500, instrument_last4: '3456' });
  const credit = f.sqlite.prepare("SELECT vl.credit_paise FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = 'fixed_asset_purchase' AND v.ref = ? AND vl.account_code = '2040'").get('asset-cheque-1');
  assert.equal(credit.credit_paise, 2500);
});
test('cheque list is tenant-scoped and clearance posts once into bank register and ledger', async t => {
  const f = fixture(t);
  const bankResponse = await f.call('/bank-accounts', { account_name: 'Test Bank', account_number: '1234567890', ifsc: 'HDFC0001234' }, 'POST');
  assert.equal(bankResponse.status, 201);
  const bankId = f.sqlite.prepare('SELECT id FROM bank_accounts WHERE company_id = ?').get('default').id;
  const insert = f.sqlite.prepare('INSERT INTO cheque_instruments (id, company_id, direction, source_type, source_ref, amount_paise, instrument_number_enc, instrument_last4, instrument_date) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)');
  insert.run('cheque-a', 'default', 'received', 'sale', 'sale-a', 5000, 'v2:encrypted', '1234', '2026-12-07');
  insert.run('cheque-issued', 'default', 'issued', 'purchase', 'purchase-a', 7000, 'v2:encrypted', '4321', '2026-12-07');
  insert.run('cheque-b', 'company-b', 'issued', 'purchase', 'purchase-b', 7000, 'v2:encrypted', '5678', '2026-12-07');
  const listResponse = await f.call('/cheques?status=pending');
  assert.equal(listResponse.status, 200);
  const list = await listResponse.json();
  assert.equal(list.length, 2);
  assert.equal(list.find(row => row.id === 'cheque-a').instrument_last4, '1234');
  assert.equal(Object.hasOwn(list[0], 'instrument_number_enc'), false);
  const otherTenant = await f.call('/cheques', undefined, 'GET', 'company-b');
  assert.equal((await otherTenant.json())[0].id, 'cheque-b');
  const clearBody = { bank_account_id: bankId, cleared_on: '2026-12-08' };
  const clearResponse = await f.call('/cheques/cheque-a/clear', clearBody, 'POST');
  assert.equal(clearResponse.status, 201, await clearResponse.text());
  const retry = await f.call('/cheques/cheque-a/clear', clearBody, 'POST');
  assert.equal(retry.status, 200);
  assert.equal((await retry.json()).duplicate, true);
  const issueResponse = await f.call('/cheques/cheque-issued/clear', clearBody, 'POST');
  assert.equal(issueResponse.status, 201, await issueResponse.text());
  const bankHistory = await f.call('/bank-accounts/' + bankId + '/transactions');
  const history = await bankHistory.json();
  assert.equal(history.filter(row => row.source === 'cheque').length, 2);
  const reportResponse = await f.call('/reports/bank-register?from=2026-12-01&to=2026-12-31');
  const report = await reportResponse.json();
  assert.equal(reportResponse.status, 200, JSON.stringify(report));
  assert.equal(report.accounts[0].net_movement_paise, -2000);
  assert.equal(report.accounts[0].transaction_count, 2);
  const posted = f.sqlite.prepare('SELECT vl.account_code, vl.debit_paise, vl.credit_paise FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = ? AND v.ref = ? ORDER BY vl.account_code').all('cheque_clearance', 'cheque-clearance:cheque-a');
  assert.deepEqual(posted.map(row => ({ ...row })), [{ account_code: '1010', debit_paise: 5000, credit_paise: 0 }, { account_code: '1020', debit_paise: 0, credit_paise: 5000 }]);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers WHERE type = ? AND ref = ?').get('cheque_clearance', 'cheque-clearance:cheque-a').n, 1);
  const issueLines = f.sqlite.prepare('SELECT vl.account_code, vl.debit_paise, vl.credit_paise FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = ? AND v.ref = ? ORDER BY vl.account_code').all('cheque_clearance', 'cheque-clearance:cheque-issued');
  assert.deepEqual(issueLines.map(row => ({ ...row })), [{ account_code: '1010', debit_paise: 0, credit_paise: 7000 }, { account_code: '2040', debit_paise: 7000, credit_paise: 0 }]);
});
