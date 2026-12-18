import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const ADMIN = 'admin-token-offline-product-gst';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql', '0004_refunds.sql', '0005_actor_identity.sql',
].map(name => readFileSync(new URL('../migrations/' + name, import.meta.url), 'utf8'));

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  sqlite.exec(readFileSync(new URL('../migrations/0090_product_gst_rate_history.sql', import.meta.url), 'utf8'));
  t.after(() => sqlite.close());
  function statement(sql, params = []) {
    return { bind: (...values) => statement(sql, values), async all() { return { results: sqlite.prepare(sql).all(...params) }; }, async first() { return sqlite.prepare(sql).get(...params) ?? null; }, async run() { return sqlite.prepare(sql).run(...params); } };
  }
  const env = { COMPANY_ID: 'company-a', POS_ADMIN_TOKEN: ADMIN, POS_TOKEN: 'till-token', DB: { prepare: sql => statement(sql) } };
  const call = (path, token = ADMIN) => worker.fetch(new Request('https://worker.test' + path, { headers: { Authorization: 'Bearer ' + token } }), env);
  const insertProduct = sqlite.prepare('INSERT INTO products (id, company_id, name, price, stock) VALUES (?, ?, ?, 100, 0)');
  insertProduct.run('tea-a', 'company-a', 'Tea A');
  insertProduct.run('tea-b', 'company-b', 'Tea B');
  sqlite.prepare("DELETE FROM product_gst_rate_history WHERE product_id IN ('tea-a', 'tea-b') AND effective_from = date('now', '+5 hours', '+30 minutes')").run();
  const insertRate = sqlite.prepare('INSERT INTO product_gst_rate_history(company_id, product_id, gst_rate_bps, effective_from) VALUES (?, ?, ?, ?)');
  const firstRateId = Number(insertRate.run('company-a', 'tea-a', 500, '2026-01-01').lastInsertRowid);
  const secondRateId = Number(insertRate.run('company-a', 'tea-a', 1200, '2026-07-01').lastInsertRowid);
  insertRate.run('company-b', 'tea-b', 1800, '2026-01-01');
  return { sqlite, call, firstRateId, secondRateId };
}

test('offline GST rate snapshot is admin-only and company-scoped', async t => {
  const f = fixture(t);
  const response = await f.call('/offline/gst-rates');
  assert.equal(response.status, 200);
  const migrated = f.sqlite.prepare("SELECT COUNT(*) AS history_count, (SELECT COUNT(*) FROM products WHERE company_id = 'default') AS product_count FROM product_gst_rate_history WHERE company_id = 'default'").get();
  assert.equal(Number(migrated.history_count), Number(migrated.product_count));
  assert.deepEqual(await response.json(), {
    company_id: 'company-a',
    rates: [
      { id: f.firstRateId, product_id: 'tea-a', gst_rate_bps: 500, effective_from: '2026-01-01' },
      { id: f.secondRateId, product_id: 'tea-a', gst_rate_bps: 1200, effective_from: '2026-07-01' },
    ],
    page_size: 500,
    next_after_id: null,
  });
  const denied = await f.call('/offline/gst-rates', 'till-token');
  assert.equal(denied.status, 401);
});

test('catalog GST inserts and edits are mirrored to the dated rate history', async t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO products (id, company_id, name, price, stock, gst_rate_bps) VALUES (?, ?, ?, 100, 0, ?)').run('new-item', 'company-a', 'New item', 500);
  const today = f.sqlite.prepare("SELECT date('now', '+5 hours', '+30 minutes') AS d").get().d;
  assert.equal(f.sqlite.prepare('SELECT gst_rate_bps FROM product_gst_rate_history WHERE company_id = ? AND product_id = ? AND effective_from = ?').get('company-a', 'new-item', today).gst_rate_bps, 500);
  f.sqlite.prepare('UPDATE products SET gst_rate_bps = ? WHERE company_id = ? AND id = ?').run(1200, 'company-a', 'new-item');
  assert.equal(f.sqlite.prepare('SELECT gst_rate_bps FROM product_gst_rate_history WHERE company_id = ? AND product_id = ? AND effective_from = ?').get('company-a', 'new-item', today).gst_rate_bps, 1200);
});

test('offline GST rate snapshot validates keyset cursor', async t => {
  const f = fixture(t);
  const response = await f.call('/offline/gst-rates?after_id=-1');
  assert.equal(response.status, 400);
  assert.deepEqual(await response.json(), { error: 'after_id must be a non-negative integer' });
});
