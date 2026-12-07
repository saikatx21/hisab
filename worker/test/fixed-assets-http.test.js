/**
 * F21 — fixed assets and straight-line depreciation, against 0044.
 *
 * Proves: buying an asset posts Dr Fixed Assets / Cr Cash-Bank and sets
 * depreciable_paise = 95% of cost (Schedule II residual floor); one full-year
 * depreciation period posts Dr Depreciation Expense / Cr Accumulated
 * Depreciation for exactly depreciable/useful_life; a partial period prorates
 * by days, not a flat 1/12; the same period cannot be posted twice for one
 * asset even with a different client_ref; depreciation stops once the
 * depreciable base is exhausted; the trial balance nets to zero; the till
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
  '0044_fixed_assets.sql',
  '0062_fixed_asset_cheque_mode.sql',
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
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN };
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

const COST = 10000000; // Rs 1,00,000
const LIFE = 5;

const buyAsset = (f, extra = {}) => f.call('/fixed-assets', {
  method: 'POST',
  body: {
    asset_name: 'Office Laptop', category: 'computer', cost_paise: COST,
    useful_life_years: LIFE, mode: 'bank', client_ref: 'fa1', purchased_on: '2026-01-01', ...extra,
  },
});
const assetId = f => f.sqlite.prepare('SELECT id FROM fixed_assets WHERE client_ref = ?').get('fa1').id;

test('buying an asset posts Dr Fixed Assets / Cr Bank and sets the 95% depreciable base', async t => {
  const f = fixture(t);
  const r = await buyAsset(f);
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));

  const assetLine = f.sqlite.prepare(
    `SELECT debit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'fixed_asset_purchase' AND voucher_lines.account_code = '1400'`
  ).get();
  assert.equal(assetLine.debit_paise, COST);
  const bankLine = f.sqlite.prepare(
    `SELECT credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'fixed_asset_purchase' AND voucher_lines.account_code = '1010'`
  ).get();
  assert.equal(bankLine.credit_paise, COST);
  assert.equal(trialNet(f.sqlite), 0);

  const asset = f.sqlite.prepare('SELECT depreciable_paise FROM fixed_assets WHERE client_ref = ?').get('fa1');
  assert.equal(asset.depreciable_paise, Math.floor(COST * 95 / 100));
});

test('one full-year period posts depreciable/useful_life and the trial balance nets zero', async t => {
  const f = fixture(t);
  await buyAsset(f);
  const id = assetId(f);

  const dep = await f.call(`/fixed-assets/${id}/depreciate`, {
    method: 'POST',
    body: { period_start: '2026-01-01', period_end: '2027-01-01', client_ref: 'dep1' },
  });
  const depBody = await dep.json();
  assert.equal(dep.status, 201, JSON.stringify(depBody));

  const depreciable = Math.floor(COST * 95 / 100);
  const expectedAnnual = Math.floor(depreciable / LIFE);
  // 365-day full year: proration factor is 1, so this should land exactly on
  // the annual figure (within the day-rounding this function uses).
  assert.equal(depBody.amount_paise, expectedAnnual);

  const expLine = f.sqlite.prepare(
    `SELECT debit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'fixed_asset_depreciation' AND voucher_lines.account_code = '5200'`
  ).get();
  assert.equal(expLine.debit_paise, expectedAnnual);
  const accumLine = f.sqlite.prepare(
    `SELECT credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'fixed_asset_depreciation' AND voucher_lines.account_code = '1410'`
  ).get();
  assert.equal(accumLine.credit_paise, expectedAnnual);
  assert.equal(trialNet(f.sqlite), 0);
});

test('a partial period prorates by days, not a flat 1/12', async t => {
  const f = fixture(t);
  await buyAsset(f);
  const id = assetId(f);

  // Exactly 30 days: 2026-01-01 to 2026-01-31.
  const dep = await f.call(`/fixed-assets/${id}/depreciate`, {
    method: 'POST',
    body: { period_start: '2026-01-01', period_end: '2026-01-31', client_ref: 'dep30' },
  });
  const body = await dep.json();
  assert.equal(dep.status, 201, JSON.stringify(body));

  const depreciable = Math.floor(COST * 95 / 100);
  const annual = Math.floor(depreciable / LIFE);
  const expected = Math.round((annual * 30) / 365);
  assert.equal(body.amount_paise, expected);
  // A flat 1/12 of the annual figure would be a different, larger number —
  // assert they actually differ so this test can't pass by coincidence.
  assert.notEqual(expected, Math.round(annual / 12));
});

test('the same period cannot be posted twice for one asset, even with a different client_ref', async t => {
  const f = fixture(t);
  await buyAsset(f);
  const id = assetId(f);

  const first = await f.call(`/fixed-assets/${id}/depreciate`, {
    method: 'POST',
    body: { period_start: '2026-01-01', period_end: '2027-01-01', client_ref: 'depA' },
  });
  assert.equal(first.status, 201);

  const again = await f.call(`/fixed-assets/${id}/depreciate`, {
    method: 'POST',
    body: { period_start: '2026-01-01', period_end: '2027-01-01', client_ref: 'depB' },
  });
  assert.equal(again.status, 409);
});

test('depreciation is idempotent on client_ref', async t => {
  const f = fixture(t);
  await buyAsset(f);
  const id = assetId(f);

  const body = { period_start: '2026-01-01', period_end: '2027-01-01', client_ref: 'dup1' };
  const first = await f.call(`/fixed-assets/${id}/depreciate`, { method: 'POST', body });
  assert.equal(first.status, 201);
  const again = await f.call(`/fixed-assets/${id}/depreciate`, { method: 'POST', body });
  assert.equal((await again.json()).duplicate, true);
});

test('depreciation stops once the depreciable base is exhausted', async t => {
  const f = fixture(t);
  // Short-lived asset so a handful of periods exhausts it quickly.
  await buyAsset(f, { useful_life_years: 1 });
  const id = assetId(f);

  const full = await f.call(`/fixed-assets/${id}/depreciate`, {
    method: 'POST',
    body: { period_start: '2026-01-01', period_end: '2027-01-01', client_ref: 'full1' },
  });
  assert.equal(full.status, 201);

  const again = await f.call(`/fixed-assets/${id}/depreciate`, {
    method: 'POST',
    body: { period_start: '2027-01-01', period_end: '2027-02-01', client_ref: 'overrun1' },
  });
  assert.equal(again.status, 409);
});

test('an unknown fixed asset is refused', async t => {
  const f = fixture(t);
  const r = await f.call('/fixed-assets/does-not-exist/depreciate', {
    method: 'POST',
    body: { period_start: '2026-01-01', period_end: '2027-01-01', client_ref: 'x1' },
  });
  assert.equal(r.status, 404);
});

test('the till token is denied; only admin.all may manage fixed assets', async t => {
  const f = fixture(t);
  const r = await f.call('/fixed-assets', { token: TOKEN });
  assert.equal(r.status, 401);
});
