/**
 * Reports expansion — cross-entity registers for banking, loans, expenses
 * and fixed assets (F18/F20/F17/F21), against their own migrations.
 *
 * Proves: bank register sums net movement per account from bank_transactions
 * directly (not voucher_lines, since a transfer posts no voucher); loan
 * summary reports current outstanding per loan, point-in-time; expense
 * summary totals per category plus other income; fixed-asset register
 * reports net book value (cost - accumulated depreciation); the till token
 * is denied on every route.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
const migrations = [
  '0001_initial.sql',
  '0002_foundation.sql',
  '0003_items_images.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0018_auth_users_sessions.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0019_parties.sql', '0020_party_transactions.sql', '0021_party_invoices.sql',
  '0022_stock_adjustments.sql', '0023_party_groups.sql', '0024_companies.sql',
  '0025_core_catalog_company_scope.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql',
  '0040_locations.sql',
  '0041_bank_accounts.sql',
  '0046_security.sql',
  '0042_loan_accounts.sql',
  '0043_expenses.sql',
  '0044_fixed_assets.sql',
  '0049_import_template_fields.sql', '0050_quantity_milliunits.sql',
  '0051_stock_adjustment_quantity_milli.sql', '0052_item_party_attribution.sql',
  '0054_sale_payment_bank_account.sql',
  '0057_cheque_accounts.sql', '0058_cheque_instruments.sql',
  '0110_bank_reconciliation_adjustments.sql', '0111_cash_bank_opening_balances.sql',
  '0059_cheque_expense_income_modes.sql', '0060_cheque_loan_modes.sql',
  '0062_fixed_asset_cheque_mode.sql', '0066_expense_item_attribution.sql', '0067_other_income_item_attribution.sql', '0068_other_income_category_attribution.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  t.after(() => sqlite.close());
  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { return sqlite.prepare(sql).get(...params) ?? null; },
      async run() { return sqlite.prepare(sql).run(...params); },
    };
  }
  const DB = {
    prepare: sql => statement(sql),
    async batch(statements) {
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const s of statements) results.push(await s.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) { sqlite.exec('ROLLBACK'); throw error; }
    },
  };
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN, ENVIRONMENT: 'test' };
  const call = (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

test('party trade summary nets returns and excludes every other company', async t => {
  const f = fixture(t);
  f.env.COMPANY_ID = 'company-a';
  f.sqlite.exec(`
    INSERT OR IGNORE INTO companies (id, code, legal_name) VALUES
      ('company-a', 'company-a', 'Company A'), ('company-b', 'company-b', 'Company B');
  `);
  const groupId = f.sqlite.prepare("INSERT INTO party_groups (company_id, name) VALUES ('company-a', 'Customers') RETURNING id").get().id;
  f.sqlite.prepare('INSERT INTO parties (id, company_id, code, name, party_type, group_id) VALUES (?, ?, ?, ?, ?, ?)').run(1, 'company-a', 'C1', 'Customer Alpha', 'customer', groupId);
  f.sqlite.prepare('INSERT INTO parties (id, company_id, code, name, party_type) VALUES (?, ?, ?, ?, ?)').run(2, 'company-a', 'S1', 'Supplier Beta', 'supplier');
  f.sqlite.prepare('INSERT INTO parties (id, company_id, code, name, party_type) VALUES (?, ?, ?, ?, ?)').run(3, 'company-b', 'O1', 'Other Tenant', 'customer');
  const sale = f.sqlite.prepare(`
    INSERT INTO sales (client_ref, company_id, party_id, total, items, sold_at, total_paise)
    VALUES (?, ?, ?, ?, '[]', ?, ?)
  `);
  sale.run('sale-a', 'company-a', 1, 100, '2026-04-15 12:00:00', 10000);
  sale.run('sale-unlinked', 'company-a', null, 20, '2026-04-16 12:00:00', 2000);
  sale.run('sale-other', 'company-b', 3, 500, '2026-04-15 12:00:00', 50000);
  f.sqlite.prepare(`
    INSERT INTO credit_notes
      (client_ref, company_id, sale_ref, original_invoice_date, registration, stock_return_mode, note_date, total_paise)
    VALUES (?, ?, ?, ?, 'regular', 'none', ?, ?)
  `).run('cn-a', 'company-a', 'sale-a', '2026-04-15', '2026-04-20 12:00:00', 1000);
  const purchase = f.sqlite.prepare(`
    INSERT INTO purchases (id, company_id, party_id, invoice_date, total_paise)
    VALUES (?, ?, ?, ?, ?)
  `);
  purchase.run(1, 'company-a', 2, '2026-04-16 12:00:00', 8000);
  purchase.run(2, 'company-a', null, '2026-04-17 12:00:00', 3000);
  purchase.run(3, 'company-b', 3, '2026-04-16 12:00:00', 70000);
  f.sqlite.prepare(`
    INSERT INTO purchase_debit_notes
      (client_ref, company_id, note_no, purchase_id, original_invoice_date, reason, registration,
       input_tax_creditable, request_fingerprint, note_date, total_paise)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
  `).run('dn-a', 'company-a', 'DN-1', 1, '2026-04-16', 'return', 'regular', 1, 'fingerprint', '2026-04-25 12:00:00', 500);

  const response = await f.call('/reports/party-trade-summary?from=2026-04-01&to=2026-04-30');
  const body = await response.json();
  assert.equal(response.status, 200, JSON.stringify(body));
  assert.deepEqual(body.sales.parties.map(row => [row.party_name, row.net_paise]), [
    ['Customer Alpha', 9000], [null, 2000],
  ]);
  assert.deepEqual(body.purchases.parties.map(row => [row.party_name, row.net_paise]), [
    ['Supplier Beta', 7500], [null, 3000],
  ]);
  assert.deepEqual(body.sales.groups.map(row => [row.party_group_name, row.net_paise]), [['Customers', 9000], [null, 2000]]);
  assert.deepEqual(body.purchases.groups.map(row => [row.party_group_name, row.net_paise]), [[null, 10500]]);
  assert.equal(body.sales.totals.net_paise, 11000);
  assert.equal(body.purchases.totals.net_paise, 10500);
  assert.doesNotMatch(JSON.stringify(body), /Other Tenant|Private Group|50000|70000/);

  const till = await f.call('/reports/party-trade-summary?from=2026-04-01&to=2026-04-30', { token: TOKEN });
  assert.equal(till.status, 401);
});

test('item-party report validates party_id and runs the company-scoped filtered route', async t => {
  const f = fixture(t);
  f.env.COMPANY_ID = 'company-a';
  f.sqlite.exec("INSERT OR IGNORE INTO companies (id, code, legal_name) VALUES ('company-a', 'company-a', 'Company A');");
  for (const value of ['0', '-1', '1.5', '1e2', '9007199254740992']) {
    const invalid = await f.call('/reports/item-party-activity?party_id=' + encodeURIComponent(value));
    assert.equal(invalid.status, 400, value);
    assert.equal((await invalid.json()).error, 'invalid_party_id');
  }
  const response = await f.call('/reports/item-party-activity?from=2026-04-01&to=2026-04-30&party_id=17');
  const body = await response.json();
  assert.equal(response.status, 200, JSON.stringify(body));
  assert.deepEqual(body.items, []);
  assert.equal(body.count, 0);
  const till = await f.call('/reports/item-party-activity?party_id=17', { token: TOKEN });
  assert.equal(till.status, 401);
});

test('bank register sums net movement per account from bank_transactions', async t => {
  const f = fixture(t);
  await f.call('/bank-accounts', { method: 'POST', body: { account_name: 'HDFC Current' } });
  const id = f.sqlite.prepare('SELECT id FROM bank_accounts').get().id;
  await f.call(`/bank-accounts/${id}/transactions`, {
    method: 'POST',
    body: { kind: 'deposit', counterparty: 'cash', amount_paise: 50000, client_ref: 'd1', txn_date: '2026-04-10' },
  });
  await f.call(`/bank-accounts/${id}/transactions`, {
    method: 'POST',
    body: { kind: 'withdrawal', counterparty: 'cash', amount_paise: 20000, client_ref: 'w1', txn_date: '2026-04-11' },
  });

  const r = await f.call('/reports/bank-register?from=2026-04-01&to=2026-04-30');
  const body = await r.json();
  assert.equal(r.status, 200, JSON.stringify(body));
  assert.equal(body.accounts.length, 1);
  assert.equal(body.accounts[0].net_movement_paise, 30000);
  assert.equal(body.accounts[0].transaction_count, 2);
  assert.equal(body.total_net_movement_paise, 30000);
});

test('bank register includes a one-time bank opening balance', async t => {
  const f = fixture(t);
  await f.call('/bank-accounts', { method: 'POST', body: { account_name: 'Opening Bank' } });
  const id = f.sqlite.prepare('SELECT id FROM bank_accounts').get().id;
  const saved = await f.call(`/bank-accounts/${id}/opening-balance`, {
    method: 'POST',
    body: { amount_paise: 725_000, txn_date: '2026-04-01', client_ref: 'bank-opening-report' },
  });
  assert.equal(saved.status, 201);
  const response = await f.call('/reports/bank-register?from=2026-04-01&to=2026-04-30');
  const report = await response.json();
  assert.equal(response.status, 200, JSON.stringify(report));
  assert.equal(report.accounts[0].net_movement_paise, 725_000);
  assert.equal(report.accounts[0].transaction_count, 1);
});

test('loan summary reports current outstanding per loan, point-in-time', async t => {
  const f = fixture(t);
  await f.call('/loan-accounts', {
    method: 'POST',
    body: {
      lender_name: 'HDFC Bank', principal_paise: 100000000, annual_rate_bps: 1200,
      tenure_months: 12, mode: 'bank', client_ref: 'loan1', started_on: '2026-01-01',
    },
  });
  const id = f.sqlite.prepare('SELECT id FROM loan_accounts').get().id;
  await f.call(`/loan-accounts/${id}/payments`, {
    method: 'POST',
    body: { amount_paise: 8884879, mode: 'bank', client_ref: 'pay1', txn_date: '2026-02-01' },
  });

  const r = await f.call('/reports/loan-summary');
  const body = await r.json();
  assert.equal(r.status, 200, JSON.stringify(body));
  assert.equal(body.loans.length, 1);
  assert.ok(body.loans[0].outstanding_principal_paise < 100000000);
  assert.ok(body.loans[0].outstanding_principal_paise > 0);
  assert.equal(body.total_outstanding_paise, body.loans[0].outstanding_principal_paise);
});

test('expense summary totals per category and other income for the period', async t => {
  const f = fixture(t);
  await f.call('/expense-categories', { method: 'POST', body: { name: 'Rent' } });
  const catId = f.sqlite.prepare('SELECT id FROM expense_categories').get().id;
  await f.call(`/expense-categories/${catId}/transactions`, {
    method: 'POST',
    body: { amount_paise: 50000, mode: 'cash', client_ref: 'rent1', txn_date: '2026-04-10' },
  });
  await f.call('/other-income', {
    method: 'POST',
    body: { amount_paise: 15000, mode: 'bank', client_ref: 'inc1', txn_date: '2026-04-10' },
  });

  const r = await f.call('/reports/expense-summary?from=2026-04-01&to=2026-04-30');
  const body = await r.json();
  assert.equal(r.status, 200, JSON.stringify(body));
  assert.equal(body.categories.length, 1);
  assert.equal(body.categories[0].total_paise, 50000);
  assert.equal(body.total_expense_paise, 50000);
  assert.equal(body.other_income_paise, 15000);
});

test('expense transaction register is company-scoped, date-filtered and paginated', async t => {
  const f = fixture(t);
  await f.call('/expense-categories', { method: 'POST', body: { name: 'Rent' } });
  const categoryId = f.sqlite.prepare('SELECT id FROM expense_categories').get().id;
  for (const [client_ref, txn_date, amount_paise] of [
    ['rent-1', '2026-04-10', 10000],
    ['rent-2', '2026-04-11', 20000],
    ['rent-3', '2026-04-12', 30000],
    ['rent-outside-period', '2026-05-01', 40000],
  ]) {
    await f.call(`/expense-categories/${categoryId}/transactions`, {
      method: 'POST',
      body: { amount_paise, mode: 'cash', client_ref, txn_date },
    });
  }

  const first = await f.call('/reports/expense-transactions?from=2026-04-01&to=2026-04-30&limit=2');
  const firstBody = await first.json();
  assert.equal(first.status, 200, JSON.stringify(firstBody));
  assert.deepEqual(firstBody.transactions.map(row => row.client_ref), ['rent-3', 'rent-2']);
  assert.equal(firstBody.transactions[0].category_name, 'Rent');
  assert.equal(firstBody.transactions[0].amount_paise, 30000);
  assert.equal(firstBody.has_more, true);

  const last = await f.call('/reports/expense-transactions?from=2026-04-01&to=2026-04-30&limit=2&offset=2');
  const lastBody = await last.json();
  assert.deepEqual(lastBody.transactions.map(row => row.client_ref), ['rent-1']);
  assert.equal(lastBody.has_more, false);

  f.env.COMPANY_ID = 'another-company';
  const otherTenant = await f.call('/reports/expense-transactions?from=2026-04-01&to=2026-04-30');
  const otherTenantBody = await otherTenant.json();
  assert.deepEqual(otherTenantBody.transactions, []);
});

test('expense transaction register validates pagination parameters', async t => {
  const f = fixture(t);
  for (const query of ['limit=0', 'limit=501', 'limit=1.5', 'offset=-1', 'offset=1.2']) {
    const r = await f.call(`/reports/expense-transactions?${query}`);
    assert.equal(r.status, 400, query);
  }
});

test('expense item report tags only active items in the current company', async t => {
  const f = fixture(t);
  f.env.COMPANY_ID = 'company-a';
  f.sqlite.exec(`
    INSERT OR IGNORE INTO companies (id, code, legal_name) VALUES
      ('company-a', 'company-a', 'Company A'), ('company-b', 'company-b', 'Company B');
    INSERT INTO products (id, name, price, stock, category, company_id)
      VALUES ('local-expense-item', 'Mixer', 100, 0, 'general', 'company-a');
    INSERT INTO products (id, name, price, stock, category, company_id)
      VALUES ('foreign-expense-item', 'Other Tenant Item', 100, 0, 'general', 'company-b');
  `);
  await f.call('/expense-categories', { method: 'POST', body: { name: 'Repairs' } });
  const categoryId = f.sqlite.prepare('SELECT id FROM expense_categories WHERE company_id = ?').get('company-a').id;

  const crossCompanyItem = await f.call(`/expense-categories/${categoryId}/transactions`, {
    method: 'POST',
    body: {
      amount_paise: 1000, mode: 'cash', client_ref: 'foreign-item-expense',
      txn_date: '2026-04-10', item_id: 'foreign-expense-item',
    },
  });
  assert.equal(crossCompanyItem.status, 404);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM expense_transactions').get().count, 0);

  const inactiveItem = f.sqlite.prepare("UPDATE products SET is_active = 0 WHERE id = 'local-expense-item'").run();
  assert.equal(inactiveItem.changes, 1);
  const inactive = await f.call(`/expense-categories/${categoryId}/transactions`, {
    method: 'POST',
    body: {
      amount_paise: 1000, mode: 'cash', client_ref: 'inactive-item-expense',
      txn_date: '2026-04-10', item_id: 'local-expense-item',
    },
  });
  assert.equal(inactive.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM expense_transactions').get().count, 0);
});

test('expense item report returns company-scoped saved item totals', async t => {
  const f = fixture(t);
  f.env.COMPANY_ID = 'company-a';
  f.sqlite.exec(`
    INSERT OR IGNORE INTO companies (id, code, legal_name) VALUES
      ('company-a', 'company-a', 'Company A'), ('company-b', 'company-b', 'Company B');
    INSERT INTO products (id, name, price, stock, category, company_id)
      VALUES ('local-expense-item', 'Mixer', 100, 0, 'general', 'company-a');
    INSERT INTO products (id, name, price, stock, category, company_id)
      VALUES ('foreign-expense-item', 'Other Tenant Item', 100, 0, 'general', 'company-b');
  `);
  await f.call('/expense-categories', { method: 'POST', body: { name: 'Repairs' } });
  const categoryId = f.sqlite.prepare('SELECT id FROM expense_categories WHERE company_id = ?').get('company-a').id;
  for (const body of [
    { amount_paise: 10000, mode: 'cash', client_ref: 'mixer-repair-1', txn_date: '2026-04-10', item_id: 'local-expense-item' },
    { amount_paise: 20000, mode: 'bank', client_ref: 'mixer-repair-2', txn_date: '2026-04-11', item_id: 'local-expense-item' },
    { amount_paise: 5000, mode: 'cash', client_ref: 'unassigned-repair', txn_date: '2026-04-12' },
  ]) {
    const saved = await f.call(`/expense-categories/${categoryId}/transactions`, { method: 'POST', body });
    assert.equal(saved.status, 201, JSON.stringify(await saved.json()));
  }
  f.sqlite.prepare('UPDATE expense_transactions SET item_name = ? WHERE company_id = ? AND client_ref = ?')
    .run('Mixer Renamed', 'company-a', 'mixer-repair-2');
  const changedRetry = await f.call(`/expense-categories/${categoryId}/transactions`, {
    method: 'POST',
    body: { amount_paise: 10000, mode: 'cash', client_ref: 'mixer-repair-1', txn_date: '2026-04-10', item_id: 'foreign-expense-item' },
  });
  assert.equal(changedRetry.status, 409);

  const report = await f.call('/reports/expense-items?from=2026-04-01&to=2026-04-30&limit=1');
  const body = await report.json();
  assert.equal(report.status, 200, JSON.stringify(body));
  assert.deepEqual(body.items.map(row => [row.item_id, row.item_name, row.total_paise, row.transaction_count]), [
    ['local-expense-item', 'Mixer Renamed', 30000, 2],
  ]);
  assert.equal(body.total_expense_paise, 35000);
  assert.equal(body.has_more, true);
  const lastPage = await f.call('/reports/expense-items?from=2026-04-01&to=2026-04-30&limit=1&offset=1');
  const lastPageBody = await lastPage.json();
  assert.deepEqual(lastPageBody.items.map(row => [row.item_id, row.item_name, row.total_paise, row.transaction_count]), [
    [null, 'Unassigned', 5000, 1],
  ]);
  assert.equal(lastPageBody.total_expense_paise, 35000);
  assert.equal(lastPageBody.has_more, false);
  f.env.COMPANY_ID = 'company-b';
  const otherTenant = await f.call('/reports/expense-items?from=2026-04-01&to=2026-04-30');
  assert.deepEqual((await otherTenant.json()).items, []);
});

test('expense item report validates pagination parameters', async t => {
  const f = fixture(t);
  for (const query of ['limit=0', 'limit=501', 'limit=1.5', 'offset=-1', 'offset=1.2']) {
    const invalid = await f.call(`/reports/expense-items?${query}`);
    assert.equal(invalid.status, 400, query);
  }
});

test('fixed-asset register reports net book value (cost minus accumulated depreciation)', async t => {
  const f = fixture(t);
  await f.call('/fixed-assets', {
    method: 'POST',
    body: {
      asset_name: 'Office Laptop', category: 'computer', cost_paise: 10000000,
      useful_life_years: 5, mode: 'bank', client_ref: 'fa1', purchased_on: '2026-01-01',
    },
  });
  const id = f.sqlite.prepare('SELECT id FROM fixed_assets').get().id;
  await f.call(`/fixed-assets/${id}/depreciate`, {
    method: 'POST',
    body: { period_start: '2026-01-01', period_end: '2027-01-01', client_ref: 'dep1' },
  });

  const r = await f.call('/reports/fixed-asset-register');
  const body = await r.json();
  assert.equal(r.status, 200, JSON.stringify(body));
  assert.equal(body.assets.length, 1);
  const asset = body.assets[0];
  assert.equal(asset.net_book_value_paise, asset.cost_paise - asset.accumulated_depreciation_paise);
  assert.ok(asset.accumulated_depreciation_paise > 0);
  assert.equal(body.total_cost_paise, asset.cost_paise);
});

test('the till token is denied on every new report route', async t => {
  const f = fixture(t);
  for (const path of [
    '/reports/bank-register', '/reports/loan-summary',
    '/reports/expense-summary', '/reports/expense-transactions', '/reports/expense-items', '/reports/fixed-asset-register',
  ]) {
    const r = await f.call(path, { token: TOKEN });
    assert.equal(r.status, 401, path);
  }
});


test('GST transaction register lists saved sales, purchases and return notes with tenant and period isolation', async t => {
  const f = fixture(t);
  f.env.COMPANY_ID = 'company-a';
  f.sqlite.exec("INSERT OR IGNORE INTO companies (id, code, legal_name) VALUES ('company-a', 'company-a', 'Company A'), ('company-b', 'company-b', 'Company B');");
  f.sqlite.prepare('INSERT INTO parties (id, company_id, code, name, party_type) VALUES (?, ?, ?, ?, ?)').run(11, 'company-a', 'C1', 'Customer Alpha', 'customer');
  f.sqlite.prepare('INSERT INTO parties (id, company_id, code, name, party_type) VALUES (?, ?, ?, ?, ?)').run(12, 'company-b', 'C2', 'Other Tenant', 'customer');
  const sale = f.sqlite.prepare(`INSERT INTO sales (client_ref, company_id, party_id, total, items, sold_at, invoice_no, place_of_supply, customer_gstin, taxable_paise, cgst_paise, sgst_paise, igst_paise, total_paise) VALUES (?, ?, ?, ?, '[]', ?, ?, ?, ?, ?, ?, ?, ?, ?)`);
  sale.run('sale-a', 'company-a', 11, 118, '2026-04-10 12:00:00', 'INV-A', '27', '27ABCDE1234F1Z5', 10000, 900, 900, 0, 11800);
  sale.run('sale-other', 'company-b', 12, 590, '2026-04-11 12:00:00', 'INV-B', '27', '27OTHER1234F1Z5', 50000, 0, 0, 9000, 59000);
  sale.run('sale-may', 'company-a', 11, 590, '2026-05-01 12:00:00', 'INV-MAY', '27', '27ABCDE1234F1Z5', 50000, 0, 0, 9000, 59000);
  const purchase = f.sqlite.prepare(`INSERT INTO purchases (id, company_id, party_id, supplier_name, supplier_gstin, supplier_inv_no, invoice_date, taxable_paise, cgst_paise, sgst_paise, igst_paise, total_paise) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`);
  purchase.run(31, 'company-a', null, 'Vendor Snapshot', '27VENDOR1234F1Z5', 'V-1', '2026-04-15 12:00:00', 5000, 0, 0, 900, 5900);
  purchase.run(32, 'company-b', null, 'Other Vendor', '27OTHER1234F1Z5', 'V-2', '2026-04-16 12:00:00', 60000, 0, 0, 10800, 70800);
  f.sqlite.prepare(`INSERT INTO credit_notes (client_ref, company_id, note_no, note_date, sale_ref, original_invoice_date, registration, place_of_supply, customer_gstin, taxable_paise, cgst_paise, sgst_paise, igst_paise, total_paise, stock_return_mode, tax_adjusted) VALUES (?, ?, ?, ?, ?, ?, 'regular', ?, ?, ?, ?, ?, ?, ?, 'none', ?)`).run('cn-a', 'company-a', 'CN-A', '2026-04-20 12:00:00', 'sale-a', '2026-04-10', '27', '27ABCDE1234F1Z5', 1000, 90, 90, 0, 1180, 1);
  f.sqlite.prepare(`INSERT INTO purchase_debit_notes (client_ref, company_id, note_no, note_date, purchase_id, original_supplier_name, original_supplier_gstin, original_invoice_date, reason, registration, supplier_state, input_tax_creditable, taxable_paise, cgst_paise, sgst_paise, igst_paise, total_paise, request_fingerprint) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'return', 'regular', '27', 1, 500, 0, 0, 90, 590, 'fingerprint')`).run('dn-a', 'company-a', 'DN-A', '2026-04-25 12:00:00', 31, 'Vendor Snapshot', '27VENDOR1234F1Z5', '2026-04-15');

  const first = await f.call('/reports/gst-transactions?from=2026-04-01&to=2026-04-30&limit=2');
  const firstBody = await first.json();
  assert.equal(first.status, 200, JSON.stringify(firstBody));
  assert.deepEqual(firstBody.transactions.map(row => row.document_type), ['debit_note', 'credit_note']);
  assert.deepEqual(firstBody.transactions.map(row => [row.document_no, row.counterparty_name, row.taxable_paise, row.igst_paise, row.tax_adjusted, row.input_tax_creditable]), [
    ['DN-A', 'Vendor Snapshot', 500, 90, null, 1],
    ['CN-A', 'Customer Alpha', 1000, 0, 1, null],
  ]);
  assert.equal(firstBody.limit, 2);
  assert.equal(firstBody.offset, 0);
  assert.equal(firstBody.has_more, true);

  const second = await f.call('/reports/gst-transactions?from=2026-04-01&to=2026-04-30&limit=2&offset=2');
  const secondBody = await second.json();
  assert.deepEqual(secondBody.transactions.map(row => [row.document_type, row.taxable_paise, row.total_paise]), [
    ['purchase', 5000, 5900], ['sale', 10000, 11800],
  ]);
  assert.equal(secondBody.has_more, false);
  assert.doesNotMatch(JSON.stringify([firstBody, secondBody]), /Other Tenant|Other Vendor|INV-MAY|27OTHER/);

  const invalid = await f.call('/reports/gst-transactions?limit=501');
  assert.equal(invalid.status, 400);
});
