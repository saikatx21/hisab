/**
 * F23 — stock transfer between locations, against 0040 + 0045.
 *
 * Proves: a transfer moves qty from source to destination at unchanged FIFO
 * cost (no COGS, no voucher — stock_lots total value is identical before and
 * after); insufficient stock at the source is refused; same from/to location
 * is refused; unknown product/location is refused; idempotent on client_ref.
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
  '0040_locations.sql',
  '0045_stock_transfers.sql',
  '0050_quantity_milliunits.sql',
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

function seed(f) {
  f.sqlite.exec("INSERT INTO products (id, name, price, stock, company_id) VALUES ('widget','Widget',100,0,'default')");
  f.sqlite.exec("INSERT INTO locations (id, company_id, name) VALUES ('locA','default','Shop A'),('locB','default','Shop B')");
  // 20 units at cost 2000 paise each, all sitting at locA.
  f.sqlite.exec(
    "INSERT INTO stock_lots (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, company_id, location_id) VALUES ('widget',20,20,40000,40000,'default','locA')"
  );
}

const totalLotValue = sqlite => sqlite.prepare('SELECT COALESCE(SUM(cost_remaining_paise),0) v FROM stock_lots').get().v;

test('a transfer moves qty to the destination location at unchanged cost', async t => {
  const f = fixture(t);
  seed(f);

  const before = totalLotValue(f.sqlite);
  const r = await f.call('/stock-transfers', {
    method: 'POST',
    body: { product_id: 'widget', from_location_id: 'locA', to_location_id: 'locB', qty: 5, client_ref: 'xfer1', txn_date: '2026-01-01' },
  });
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));
  assert.equal(body.cost_paise, 10000); // 5 units * 2000 paise/unit

  const after = totalLotValue(f.sqlite);
  assert.equal(after, before); // total stock value unchanged

  const atB = f.sqlite.prepare("SELECT SUM(qty_remaining) q FROM stock_lots WHERE location_id = 'locB'").get().q;
  assert.equal(atB, 5);
  const atA = f.sqlite.prepare("SELECT SUM(qty_remaining) q FROM stock_lots WHERE location_id = 'locA'").get().q;
  assert.equal(atA, 15);

  // No voucher was posted for a transfer.
  const vouchers = f.sqlite.prepare("SELECT COUNT(*) n FROM vouchers WHERE type LIKE '%transfer%'").get().n;
  assert.equal(vouchers, 0);
});

test('insufficient stock at the source is refused', async t => {
  const f = fixture(t);
  seed(f);
  const r = await f.call('/stock-transfers', {
    method: 'POST',
    body: { product_id: 'widget', from_location_id: 'locA', to_location_id: 'locB', qty: 999, client_ref: 'over1', txn_date: '2026-01-01' },
  });
  assert.equal(r.status, 409);
});

test('same from/to location is refused', async t => {
  const f = fixture(t);
  seed(f);
  const r = await f.call('/stock-transfers', {
    method: 'POST',
    body: { product_id: 'widget', from_location_id: 'locA', to_location_id: 'locA', qty: 1, client_ref: 'same1', txn_date: '2026-01-01' },
  });
  assert.equal(r.status, 400);
});

test('unknown product or location is refused', async t => {
  const f = fixture(t);
  seed(f);
  const badProduct = await f.call('/stock-transfers', {
    method: 'POST',
    body: { product_id: 'no-such-item', from_location_id: 'locA', to_location_id: 'locB', qty: 1, client_ref: 'p1', txn_date: '2026-01-01' },
  });
  assert.equal(badProduct.status, 404);

  const badLocation = await f.call('/stock-transfers', {
    method: 'POST',
    body: { product_id: 'widget', from_location_id: 'locA', to_location_id: 'no-such-location', qty: 1, client_ref: 'l1', txn_date: '2026-01-01' },
  });
  assert.equal(badLocation.status, 404);
});

test('transfers are idempotent on client_ref', async t => {
  const f = fixture(t);
  seed(f);
  const body = { product_id: 'widget', from_location_id: 'locA', to_location_id: 'locB', qty: 2, client_ref: 'dup1', txn_date: '2026-01-01' };
  const first = await f.call('/stock-transfers', { method: 'POST', body });
  assert.equal(first.status, 201);
  const again = await f.call('/stock-transfers', { method: 'POST', body });
  assert.equal((await again.json()).duplicate, true);
});

test('the till token (inventory.read only) cannot post a transfer', async t => {
  const f = fixture(t);
  seed(f);
  const r = await f.call('/stock-transfers', {
    token: TOKEN,
    method: 'POST',
    body: { product_id: 'widget', from_location_id: 'locA', to_location_id: 'locB', qty: 1, client_ref: 'denied1', txn_date: '2026-01-01' },
  });
  assert.equal(r.status, 401);
});
