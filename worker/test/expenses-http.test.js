/**
 * F17 — expense categories, expense transactions and other income, against
 * 0043.
 *
 * Proves: creating a category auto-creates its backing account as a child of
 * 5400 Operating Expenses, company-qualified in the code; an expense payment
 * posts Dr <category account> / Cr Cash/Bank; other income posts the mirror
 * (Dr Cash/Bank / Cr Other Income 4200); two companies can each create a
 * "Rent" category without colliding; transactions are idempotent on
 * client_ref and reject a reused ref for a different transaction; an unknown
 * or inactive category is refused; the trial balance nets to zero; the till
 * token is denied.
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
  '0025_core_catalog_company_scope.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql',
  '0040_locations.sql',
  '0043_expenses.sql',
  '0066_expense_item_attribution.sql',
  '0067_other_income_item_attribution.sql',
  '0068_other_income_category_attribution.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));
const otherIncomeFenceMigration = readFileSync(
  new URL('../migrations/0092_local_primary_writer_other_income_fence.sql', import.meta.url), 'utf8',
);
const expenseFenceMigration = readFileSync(
  new URL('../migrations/0093_local_primary_writer_expense_fence.sql', import.meta.url), 'utf8',
);
const companyScopedVoucherRefMigration = readFileSync(
  new URL('../migrations/0098_company_scoped_voucher_ref.sql', import.meta.url), 'utf8',
);

function fixture(t, { companyId = 'default' } = {}) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  sqlite.exec('CREATE TABLE offline_sync_device_events (company_id TEXT NOT NULL, after_json TEXT NOT NULL)');
  sqlite.exec(otherIncomeFenceMigration);
  sqlite.exec(expenseFenceMigration);
  sqlite.exec(companyScopedVoucherRefMigration);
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
  const env = { DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN };
  const call = (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const trialNet = sqlite => {
  const r = sqlite.prepare(
    'SELECT COALESCE(SUM(debit_paise),0) d, COALESCE(SUM(credit_paise),0) c FROM voucher_lines'
  ).get();
  return r.d - r.c;
};

const createCategory = (f, name = 'Rent') => f.call('/expense-categories', { method: 'POST', body: { name } });
const categoryId = (f, name = 'Rent') =>
  f.sqlite.prepare('SELECT id FROM expense_categories WHERE name = ?').get(name).id;

test('creating a category auto-creates a child account of 5400, company-qualified', async t => {
  const f = fixture(t);
  const r = await createCategory(f);
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));
  assert.equal(body.account_code, 'exp:default:rent');

  const account = f.sqlite.prepare('SELECT type, parent_code FROM accounts WHERE code = ?').get(body.account_code);
  assert.equal(account.type, 'expense');
  assert.equal(account.parent_code, '5400');
});

test('two companies can each create a "Rent" category without colliding', async t => {
  // One fixture/database; two env objects pointed at the same DB binding but
  // different COMPANY_ID, so this actually exercises the shared `accounts`
  // table rather than two isolated in-memory databases that could never collide.
  const f = fixture(t, { companyId: 'company-a' });
  const callAs = companyId => (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), { DB: f.env.DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN });
  };

  const rA = await callAs('company-a')('/expense-categories', { method: 'POST', body: { name: 'Rent' } });
  assert.equal(rA.status, 201, await rA.text());

  const rB = await callAs('company-b')('/expense-categories', { method: 'POST', body: { name: 'Rent' } });
  const bodyB = await rB.json();
  assert.equal(rB.status, 201, JSON.stringify(bodyB));

  const codes = f.sqlite.prepare(
    "SELECT company_id, account_code FROM expense_categories WHERE name = 'Rent' ORDER BY company_id"
  ).all();
  assert.equal(codes.length, 2);
  assert.notEqual(codes[0].account_code, codes[1].account_code);
});

test('a duplicate category name in the same company is refused', async t => {
  const f = fixture(t);
  await createCategory(f);
  const again = await createCategory(f);
  assert.equal(again.status, 409);
});

test('an expense payment posts Dr <category account> / Cr Cash and the trial balance nets zero', async t => {
  const f = fixture(t);
  await createCategory(f);
  const id = categoryId(f);

  const pay = await f.call(`/expense-categories/${id}/transactions`, {
    method: 'POST',
    body: { amount_paise: 50000, mode: 'cash', client_ref: 'rent1', txn_date: '2026-04-10' },
  });
  const payBody = await pay.json();
  assert.equal(pay.status, 201, JSON.stringify(payBody));

  const expLine = f.sqlite.prepare(
    `SELECT debit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'expense' AND voucher_lines.account_code = 'exp:default:rent'`
  ).get();
  assert.equal(expLine.debit_paise, 50000);
  const cashLine = f.sqlite.prepare(
    `SELECT credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'expense' AND voucher_lines.account_code = '1000'`
  ).get();
  assert.equal(cashLine.credit_paise, 50000);
  assert.equal(trialNet(f.sqlite), 0);
});

test('other income posts Dr Bank / Cr Other Income (4200)', async t => {
  const f = fixture(t);
  const r = await f.call('/other-income', {
    method: 'POST',
    body: { amount_paise: 15000, mode: 'bank', client_ref: 'inc1', txn_date: '2026-04-10' },
  });
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));

  const bankLine = f.sqlite.prepare(
    `SELECT debit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'other_income' AND voucher_lines.account_code = '1010'`
  ).get();
  assert.equal(bankLine.debit_paise, 15000);
  const incomeLine = f.sqlite.prepare(
    `SELECT credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'other_income' AND voucher_lines.account_code = '4200'`
  ).get();
  assert.equal(incomeLine.credit_paise, 15000);
  assert.equal(trialNet(f.sqlite), 0);
});

test('other-income register supports inclusive date filters and offset pagination within the tenant', async t => {
  const f = fixture(t, { companyId: 'company-a' });
  const callAs = companyId => (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), { DB: f.env.DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN });
  };
  const add = (call, client_ref, txn_date) => call('/other-income', {
    method: 'POST', body: { amount_paise: 1000, mode: 'cash', client_ref, txn_date },
  });

  await add(callAs('company-a'), 'income-a1', '2026-04-10');
  await add(callAs('company-a'), 'income-a2', '2026-04-16');
  await add(callAs('company-a'), 'income-a3', '2026-04-20');
  await add(callAs('company-b'), 'income-b1', '2026-04-18');

  const page = await callAs('company-a')('/other-income?from=2026-04-15&to=2026-04-20&limit=1&offset=1');
  assert.equal(page.status, 200);
  const rows = await page.json();
  assert.equal(rows.length, 1);
  assert.equal(rows[0].client_ref, 'income-a2');

  const otherTenant = await callAs('company-b')('/other-income?from=2026-04-15&to=2026-04-20');
  assert.deepEqual((await otherTenant.json()).map(row => row.client_ref), ['income-b1']);
});

test('Other Income report returns saved transactions with report paging and tenant scope', async t => {
  const f = fixture(t, { companyId: 'company-a' });
  const callAs = companyId => (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), { DB: f.env.DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN });
  };
  const add = (call, client_ref, txn_date) => call('/other-income', {
    method: 'POST', body: { amount_paise: 1250, mode: 'cash', narration: 'rent refund', client_ref, txn_date },
  });

  await add(callAs('company-a'), 'income-r1', '2026-04-16');
  await add(callAs('company-a'), 'income-r2', '2026-04-20');
  await add(callAs('company-b'), 'income-other', '2026-04-18');

  const response = await callAs('company-a')(
    '/reports/other-income-transactions?from=2026-04-15&to=2026-04-30&limit=1',
  );
  assert.equal(response.status, 200);
  const report = await response.json();
  assert.equal(report.period.from, '2026-04-15');
  assert.equal(report.period.to, '2026-04-30');
  assert.equal(report.limit, 1);
  assert.equal(report.offset, 0);
  assert.equal(report.has_more, true);
  assert.deepEqual(report.transactions.map(row => row.client_ref), ['income-r2']);
  assert.equal(report.transactions[0].amount_paise, 1250);
  assert.equal(report.transactions[0].narration, 'rent refund');

  const otherTenant = await callAs('company-b')('/reports/other-income-transactions');
  assert.deepEqual((await otherTenant.json()).transactions.map(row => row.client_ref), ['income-other']);

  for (const query of ['?limit=0', '?limit=501', '?offset=-1']) {
    const invalid = await callAs('company-a')(`/reports/other-income-transactions${query}`);
    assert.equal(invalid.status, 400, query);
  }
  const denied = await callAs('company-a')('/reports/other-income-transactions', { token: TOKEN });
  assert.equal(denied.status, 401);
});

test('Other Income item report groups saved item snapshots and isolates companies', async t => {
  const f = fixture(t, { companyId: 'company-a' });
  f.sqlite.exec(`
    INSERT INTO products (id, name, price, stock, category, company_id)
      VALUES ('income-item-a', 'Pump', 100, 0, 'general', 'company-a');
    INSERT INTO products (id, name, price, stock, category, company_id)
      VALUES ('income-item-b', 'Foreign Item', 100, 0, 'general', 'company-b');
  `);
  const callAs = companyId => (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), { DB: f.env.DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN });
  };
  const add = (companyCall, clientRef, amountPaise, itemId) => companyCall('/other-income', {
    method: 'POST', body: { amount_paise: amountPaise, mode: 'cash', client_ref: clientRef, txn_date: '2026-04-16', item_id: itemId },
  });

  assert.equal((await add(callAs('company-a'), 'inc-item-1', 1000, 'income-item-a')).status, 201);
  assert.equal((await add(callAs('company-a'), 'inc-item-2', 2000, 'income-item-a')).status, 201);
  assert.equal((await add(callAs('company-a'), 'inc-unassigned', 500, null)).status, 201);
  assert.equal(trialNet(f.sqlite), 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS count FROM vouchers WHERE type = 'other_income'").get().count, 3);
  assert.equal(f.sqlite.prepare(
    "SELECT SUM(vl.credit_paise) AS credit FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = 'other_income' AND vl.account_code = '4200'"
  ).get().credit, 3500);
  assert.equal((await add(callAs('company-a'), 'inc-foreign', 1000, 'income-item-b')).status, 404);
  const changedRetry = await add(callAs('company-a'), 'inc-item-1', 1000, 'income-item-b');
  assert.equal(changedRetry.status, 409);

  f.sqlite.prepare('UPDATE other_income_transactions SET item_name = ? WHERE company_id = ? AND client_ref = ?')
    .run('Pump Renamed', 'company-a', 'inc-item-2');
  const report = await callAs('company-a')('/reports/other-income-items?from=2026-04-01&to=2026-04-30&limit=1');
  const body = await report.json();
  assert.equal(report.status, 200, JSON.stringify(body));
  assert.deepEqual(body.items.map(row => [row.item_id, row.item_name, row.total_paise, row.transaction_count]), [
    ['income-item-a', 'Pump Renamed', 3000, 2],
  ]);
  assert.equal(body.total_income_paise, 3500);
  assert.equal(body.has_more, true);
  const lastPage = await callAs('company-a')('/reports/other-income-items?from=2026-04-01&to=2026-04-30&limit=1&offset=1');
  assert.deepEqual((await lastPage.json()).items.map(row => [row.item_id, row.item_name, row.total_paise]), [
    [null, 'Unassigned', 500],
  ]);
  const otherTenant = await callAs('company-b')('/reports/other-income-items?from=2026-04-01&to=2026-04-30');
  assert.deepEqual((await otherTenant.json()).items, []);
  const denied = await callAs('company-a')('/reports/other-income-items', { token: TOKEN });
  assert.equal(denied.status, 401);
});

test('Other Income category report groups saved names, keeps unassigned totals, and is tenant-scoped', async t => {
  const f = fixture(t, { companyId: 'company-a' });
  const callAs = companyId => (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), { DB: f.env.DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN });
  };
  const add = (call, clientRef, amountPaise, categoryName) => call('/other-income', {
    method: 'POST', body: { amount_paise: amountPaise, mode: 'bank', client_ref: clientRef, txn_date: '2026-04-17', category_name: categoryName },
  });
  assert.equal((await add(callAs('company-a'), 'category-1', 1200, 'Asset Sale')).status, 201);
  assert.equal((await add(callAs('company-a'), 'category-1', 1200, 'Different')).status, 409);
  assert.equal((await add(callAs('company-a'), 'category-2', 800, 'Asset Sale')).status, 201);
  assert.equal((await add(callAs('company-a'), 'category-unassigned', 300, null)).status, 201);
  assert.equal((await add(callAs('company-b'), 'category-foreign', 500, 'Asset Sale')).status, 201);
  assert.equal(trialNet(f.sqlite), 0);
  assert.equal(f.sqlite.prepare(
    "SELECT SUM(vl.credit_paise) AS credit FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = 'other_income' AND vl.account_code = '4200'"
  ).get().credit, 2800);

  const report = await callAs('company-a')('/reports/other-income-categories?from=2026-04-01&to=2026-04-30&limit=1');
  const body = await report.json();
  assert.equal(report.status, 200, JSON.stringify(body));
  assert.deepEqual(body.categories.map(row => [row.category_name, row.total_paise, row.transaction_count]), [
    ['Asset Sale', 2000, 2],
  ]);
  assert.equal(body.total_income_paise, 2300);
  assert.equal(body.has_more, true);
  const lastPage = await callAs('company-a')('/reports/other-income-categories?from=2026-04-01&to=2026-04-30&limit=1&offset=1');
  assert.deepEqual((await lastPage.json()).categories.map(row => [row.category_name, row.total_paise]), [['Unassigned', 300]]);
  const otherTenant = await callAs('company-b')('/reports/other-income-categories?from=2026-04-01&to=2026-04-30');
  assert.equal((await otherTenant.json()).total_income_paise, 500);
  assert.equal((await callAs('company-a')('/reports/other-income-categories', { token: TOKEN })).status, 401);
  const invalid = await callAs('company-a')('/other-income', {
    method: 'POST', body: { amount_paise: 100, mode: 'cash', client_ref: 'bad-category', txn_date: '2026-04-17', category_name: ' '.repeat(101) },
  });
  assert.equal(invalid.status, 400);
});

test('other-income register rejects invalid date ranges and pagination', async t => {
  const f = fixture(t);
  for (const query of [
    '?from=2026-02-30',
    '?from=2026-04-20&to=2026-04-19',
    '?limit=0',
    '?limit=501',
    '?offset=-1',
  ]) {
    const response = await f.call(`/other-income${query}`);
    assert.equal(response.status, 400, query);
  }
});

test('expense and other-income transactions are idempotent and reject a reused ref for a different amount', async t => {
  const f = fixture(t);
  await createCategory(f);
  const id = categoryId(f);

  const expBody = { amount_paise: 1000, mode: 'cash', client_ref: 'dup1', txn_date: '2026-04-10' };
  const first = await f.call(`/expense-categories/${id}/transactions`, { method: 'POST', body: expBody });
  assert.equal(first.status, 201);
  const again = await f.call(`/expense-categories/${id}/transactions`, { method: 'POST', body: expBody });
  assert.equal((await again.json()).duplicate, true);
  const conflict = await f.call(`/expense-categories/${id}/transactions`, {
    method: 'POST', body: { ...expBody, amount_paise: 9999 },
  });
  assert.equal(conflict.status, 409);

  const incBody = { amount_paise: 2000, mode: 'bank', client_ref: 'dupinc1', txn_date: '2026-04-10' };
  const firstInc = await f.call('/other-income', { method: 'POST', body: incBody });
  assert.equal(firstInc.status, 201);
  const againInc = await f.call('/other-income', { method: 'POST', body: incBody });
  assert.equal((await againInc.json()).duplicate, true);
});

test('expense client_ref idempotency is scoped to each company', async t => {
  const f = fixture(t, { companyId: 'company-a' });
  const callAs = companyId => (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), { DB: f.env.DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN });
  };

  const categoryAResponse = await callAs('company-a')('/expense-categories', {
    method: 'POST', body: { name: 'Rent' },
  });
  const categoryA = await categoryAResponse.json();
  assert.equal(categoryAResponse.status, 201, JSON.stringify(categoryA));
  const categoryAId = f.sqlite.prepare(
    "SELECT id FROM expense_categories WHERE company_id = 'company-a' AND name = 'Rent'"
  ).get().id;
  const categoryBResponse = await callAs('company-b')('/expense-categories', {
    method: 'POST', body: { name: 'Rent' },
  });
  const categoryB = await categoryBResponse.json();
  assert.equal(categoryBResponse.status, 201, JSON.stringify(categoryB));
  const categoryBId = f.sqlite.prepare(
    "SELECT id FROM expense_categories WHERE company_id = 'company-b' AND name = 'Rent'"
  ).get().id;

  const categoryIds = { 'company-a': categoryAId, 'company-b': categoryBId };
  const expense = companyId => callAs(companyId)(`/expense-categories/${categoryIds[companyId]}/transactions`, {
    method: 'POST',
    body: { amount_paise: 2750, mode: 'cash', client_ref: 'shared-expense-ref', txn_date: '2026-04-10' },
  });
  const firstA = await expense('company-a');
  assert.equal(firstA.status, 201, await firstA.text());
  const firstB = await expense('company-b');
  assert.equal(firstB.status, 201, await firstB.text());

  const retryA = await expense('company-a');
  const retryBody = await retryA.json();
  assert.equal(retryA.status, 200, JSON.stringify(retryBody));
  assert.equal(retryBody.duplicate, true);

  assert.deepEqual(f.sqlite.prepare(
    `SELECT company_id, expense_category_id, amount_paise, client_ref
       FROM expense_transactions WHERE client_ref = ? ORDER BY company_id`
  ).all('shared-expense-ref').map(row => [row.company_id, row.expense_category_id, row.amount_paise, row.client_ref]), [
    ['company-a', categoryAId, 2750, 'shared-expense-ref'],
    ['company-b', categoryBId, 2750, 'shared-expense-ref'],
  ]);
  assert.deepEqual(f.sqlite.prepare(
    `SELECT company_id, type, ref FROM vouchers WHERE type = 'expense' AND ref = ? ORDER BY company_id`
  ).all('shared-expense-ref').map(row => [row.company_id, row.type, row.ref]), [
    ['company-a', 'expense', 'shared-expense-ref'],
    ['company-b', 'expense', 'shared-expense-ref'],
  ]);
  assert.equal(f.sqlite.prepare(
    "SELECT COUNT(*) AS count FROM expense_transactions WHERE client_ref = 'shared-expense-ref'"
  ).get().count, 2);
  assert.equal(f.sqlite.prepare(
    "SELECT COUNT(*) AS count FROM vouchers WHERE type = 'expense' AND ref = 'shared-expense-ref'"
  ).get().count, 2);
});

test('Other Income client_ref idempotency is scoped to each company', async t => {
  const f = fixture(t, { companyId: 'company-a' });
  const callAs = companyId => (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), { DB: f.env.DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN });
  };
  const sharedBody = {
    amount_paise: 3250, mode: 'bank', narration: 'shared income ref',
    client_ref: 'shared-income-ref', txn_date: '2026-04-12',
  };
  const postIncome = (companyId, body = sharedBody) => callAs(companyId)('/other-income', {
    method: 'POST', body,
  });

  for (const companyId of ['company-a', 'company-b']) {
    const first = await postIncome(companyId);
    const firstBody = await first.json();
    assert.equal(first.status, 201, JSON.stringify(firstBody));

    const retry = await postIncome(companyId);
    const retryBody = await retry.json();
    assert.equal(retry.status, 200, JSON.stringify(retryBody));
    assert.equal(retryBody.duplicate, true);
  }

  const changedPayload = await postIncome('company-a', { ...sharedBody, amount_paise: 3251 });
  assert.equal(changedPayload.status, 409);

  assert.deepEqual(f.sqlite.prepare(
    `SELECT company_id, amount_paise, mode, narration, client_ref, voucher_ref
       FROM other_income_transactions WHERE client_ref = ? ORDER BY company_id`
  ).all('shared-income-ref').map(row => [
    row.company_id, row.amount_paise, row.mode, row.narration, row.client_ref, row.voucher_ref,
  ]), [
    ['company-a', 3250, 'bank', 'shared income ref', 'shared-income-ref', 'shared-income-ref'],
    ['company-b', 3250, 'bank', 'shared income ref', 'shared-income-ref', 'shared-income-ref'],
  ]);
  assert.deepEqual(f.sqlite.prepare(
    `SELECT company_id, type, ref FROM vouchers WHERE type = 'other_income' AND ref = ? ORDER BY company_id`
  ).all('shared-income-ref').map(row => [row.company_id, row.type, row.ref]), [
    ['company-a', 'other_income', 'shared-income-ref'],
    ['company-b', 'other_income', 'shared-income-ref'],
  ]);

  const companyBRegister = await callAs('company-b')('/other-income');
  const companyBRows = await companyBRegister.json();
  assert.equal(companyBRegister.status, 200);
  assert.deepEqual(companyBRows.map(row => row.client_ref), ['shared-income-ref']);
  assert.equal(companyBRows.some(row => row.company_id === 'company-a'), false);
  assert.equal(f.sqlite.prepare(
    "SELECT COUNT(*) AS count FROM other_income_transactions WHERE client_ref = 'shared-income-ref'"
  ).get().count, 2);
  assert.equal(f.sqlite.prepare(
    "SELECT COUNT(*) AS count FROM vouchers WHERE type = 'other_income' AND ref = 'shared-income-ref'"
  ).get().count, 2);
});

test('legacy Other Income posting is fenced after a local primary writer is assigned', async t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', JSON.stringify({ is_primary_writer: true, status: 'active' }));
  const response = await f.call('/other-income', {
    method: 'POST',
    body: { amount_paise: 2000, mode: 'bank', client_ref: 'writer-owned-income', txn_date: '2026-04-10' },
  });
  assert.equal(response.status, 409);
  assert.deepEqual(await response.json(), { error: 'local_primary_writer_owns_other_income' });
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM other_income_transactions').get().count, 0);
  assert.throws(() => f.sqlite.prepare(`INSERT INTO other_income_transactions
    (company_id, amount_paise, mode, txn_date, narration, client_ref, voucher_ref)
    VALUES ('default', 2000, 'bank', '2026-04-10', '', 'blocked-direct', 'blocked-direct')`).run(),
  /local_primary_writer_owns_other_income/);
  f.env.COMPANY_ID = 'company-b';
  const otherCompany = await f.call('/other-income', {
    method: 'POST',
    body: { amount_paise: 2000, mode: 'bank', client_ref: 'other-company-income', txn_date: '2026-04-10' },
  });
  assert.equal(otherCompany.status, 201, 'a writer assigned in one company must not block another tenant');
});

test('legacy Expense posting is fenced after a local primary writer is assigned per company', async t => {
  const f = fixture(t);
  await createCategory(f);
  const id = categoryId(f);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', JSON.stringify({ is_primary_writer: true, status: 'active' }));
  const response = await f.call(`/expense-categories/${id}/transactions`, {
    method: 'POST',
    body: { amount_paise: 2000, mode: 'bank', client_ref: 'writer-owned-expense', txn_date: '2026-04-10' },
  });
  assert.equal(response.status, 409);
  assert.deepEqual(await response.json(), { error: 'local_primary_writer_owns_expense' });
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM expense_transactions').get().count, 0);
  assert.throws(() => f.sqlite.prepare(`INSERT INTO expense_transactions
    (company_id, expense_category_id, amount_paise, mode, txn_date, narration, client_ref, voucher_ref)
    VALUES ('default', ?, 2000, 'bank', '2026-04-10', '', 'blocked-direct-expense', 'blocked-direct-expense')`).run(id),
  /local_primary_writer_owns_expense/);
  f.env.COMPANY_ID = 'company-b';
  const otherCompany = await f.call(`/expense-categories/${id}/transactions`, {
    method: 'POST',
    body: { amount_paise: 2000, mode: 'bank', client_ref: 'other-company-expense', txn_date: '2026-04-10' },
  });
  assert.notEqual(otherCompany.status, 409, 'writer assignment must be scoped to the company');
});

test('an unknown expense category is refused', async t => {
  const f = fixture(t);
  const r = await f.call('/expense-categories/999/transactions', {
    method: 'POST',
    body: { amount_paise: 1000, mode: 'cash', client_ref: 'x1', txn_date: '2026-04-10' },
  });
  assert.equal(r.status, 404);
});

test('the till token is denied; only admin.all may manage expenses and other income', async t => {
  const f = fixture(t);
  const r1 = await f.call('/expense-categories', { token: TOKEN });
  assert.equal(r1.status, 401);
  const r2 = await f.call('/other-income', { token: TOKEN });
  assert.equal(r2.status, 401);
});
