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
  '0025_core_catalog_company_scope.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql',
  '0040_locations.sql',
  '0041_bank_accounts.sql',
  '0042_loan_accounts.sql',
  '0043_expenses.sql',
  '0044_fixed_assets.sql',
  '0054_sale_payment_bank_account.sql',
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
    '/reports/expense-summary', '/reports/fixed-asset-register',
  ]) {
    const r = await f.call(path, { token: TOKEN });
    assert.equal(r.status, 401, path);
  }
});
