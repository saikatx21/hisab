/**
 * UPI payment-URI HTTP route + merchant VPA settings.
 *
 * Proves: the merchant VPA/name round-trip through PUT/GET settings and GET
 * /shop; a malformed VPA is rejected at settings write; GET /upi/payment-uri
 * builds the exact URI for an amount; it 409s when no VPA is configured; a
 * till/sales session may call it (counter use); and it never creates a sale.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const FIELD_ENCRYPTION_KEY = Buffer.from('u'.repeat(32)).toString('base64');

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
  '0010_projects_timesheets.sql',
  '0011_service_posting_foundation.sql',
  '0012_service_billing_gating.sql',
  '0013_service_invoices.sql',
  '0014_service_receipts.sql',
  '0015_tds_receipts_26as.sql',
  '0016_service_wip.sql',
  '0017_service_over_time.sql',
  '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql',
  '0019_parties.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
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
  const env = {
    DB, COMPANY_ID: 'shop-a', POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN,
    FIELD_ENCRYPTION_KEY,
  };
  const call = (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const setVpa = (f, vpa, name) => f.call('/settings', {
  method: 'PUT',
  body: { merchant_upi_vpa: vpa, merchant_upi_name: name },
});

const parseUri = uri => {
  const out = {};
  for (const pair of uri.slice(uri.indexOf('?') + 1).split('&')) {
    const [k, v] = pair.split('=');
    out[k] = decodeURIComponent(v);
  }
  return out;
};

test('merchant UPI VPA round-trips through settings and GET /shop (normalised)', async t => {
  const f = fixture(t);
  const put = await setVpa(f, 'Merchant@OKBank', 'ACME Store');
  assert.equal(put.status, 200, await put.text());

  const shop = await (await f.call('/shop', { token: TOKEN })).json();
  assert.equal(shop.merchant_upi_vpa, 'merchant@okbank', 'VPA stored lower-cased');
  assert.equal(shop.merchant_upi_name, 'ACME Store');
});

test('a malformed VPA is rejected at settings write', async t => {
  const f = fixture(t);
  const res = await setVpa(f, 'not-a-vpa', 'x');
  assert.equal(res.status, 400, await res.text());
});

test('GET /upi/payment-uri builds the exact URI for an amount', async t => {
  const f = fixture(t);
  await setVpa(f, 'shop@ybl', 'Corner Shop');
  const res = await f.call('/upi/payment-uri?amount_paise=11800&note=Bill%2042&ref=A%2F26-27%2F0007');
  const body = await res.json();
  assert.equal(res.status, 200, JSON.stringify(body));
  const p = parseUri(body.uri);
  assert.equal(p.pa, 'shop@ybl');
  assert.equal(p.pn, 'Corner Shop');
  assert.equal(p.am, '118.00');
  assert.equal(p.cu, 'INR');
  assert.equal(p.tn, 'Bill 42');
  assert.equal(p.tr, 'A/26-27/0007');
  assert.equal(body.amount_paise, 11800);
  assert.equal(body.vpa, 'shop@ybl');
});

test('the payee name falls back to legal_name then Merchant', async t => {
  const f = fixture(t);
  await f.call('/settings', { method: 'PUT', body: { merchant_upi_vpa: 'shop@ybl', legal_name: 'Legal Pvt Ltd' } });
  const body = await (await f.call('/upi/payment-uri?amount_paise=100')).json();
  assert.equal(parseUri(body.uri).pn, 'Legal Pvt Ltd');
});

test('no configured VPA yields a 409', async t => {
  const f = fixture(t);
  const res = await f.call('/upi/payment-uri?amount_paise=100');
  assert.equal(res.status, 409, await res.text());
});

test('a non-positive or missing amount is a 400', async t => {
  const f = fixture(t);
  await setVpa(f, 'shop@ybl', 'Shop');
  assert.equal((await f.call('/upi/payment-uri?amount_paise=0')).status, 400);
  assert.equal((await f.call('/upi/payment-uri?amount_paise=-5')).status, 400);
  assert.equal((await f.call('/upi/payment-uri')).status, 400);
  assert.equal((await f.call('/upi/payment-uri?amount_paise=1.5')).status, 400);
});

test('a till/sales token may generate a payment URI (counter use) but no sale is created', async t => {
  const f = fixture(t);
  await setVpa(f, 'shop@ybl', 'Shop');
  const res = await f.call('/upi/payment-uri?amount_paise=5000', { token: TOKEN });
  assert.equal(res.status, 200, await res.text());
  const sales = f.sqlite.prepare('SELECT COUNT(*) n FROM sales').get().n;
  assert.equal(sales, 0, 'generating a QR creates no sale');
  const vouchers = f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n;
  assert.equal(vouchers, 0, 'and posts nothing');
});
