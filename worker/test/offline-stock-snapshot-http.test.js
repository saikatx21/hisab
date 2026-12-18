import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const ADMIN = 'admin-token-x';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql', '0004_refunds.sql', '0005_actor_identity.sql',
  '0007_sale_payments.sql', '0008_supplier_returns.sql',
  '0026_core_financial_company_scope.sql', '0040_locations.sql',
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
  const env = {
    COMPANY_ID: 'company-a',
    POS_ADMIN_TOKEN: ADMIN,
    POS_TOKEN: 'test-token',
    DB: { prepare: sql => statement(sql) },
  };
  const call = (path, token = ADMIN) => worker.fetch(new Request(`https://worker.test${path}`, {
    headers: { Authorization: `Bearer ${token}` },
  }), env);
  return { sqlite, call };
}

test('offline FIFO snapshot returns ordered costed lots for only the active company', async t => {
  const f = fixture(t);
  f.sqlite.exec(`
    INSERT INTO products (id, name, price, stock, company_id)
      VALUES ('item-a', 'A', 100, 0, 'company-a'), ('item-b', 'B', 100, 0, 'company-b');
    INSERT INTO locations (id, company_id, name)
      VALUES ('loc-a', 'company-a', 'Main'), ('loc-b', 'company-b', 'Main');
    INSERT INTO stock_lots
      (product_id, qty_in, qty_remaining, qty_in_milli, qty_remaining_milli,
       cost_in_paise, cost_remaining_paise, received_at, company_id, location_id)
      VALUES ('item-a', 2, 2, 1500, 1500, 3501, 3501, '2026-01-02', 'company-a', 'loc-a'),
             ('item-a', 1, 1, 1000, 1000, 2200, 2200, '2026-01-01', 'company-a', 'loc-a'),
             ('item-a', 1, 0, 1000, 0, 1500, 0, '2025-12-01', 'company-a', 'loc-a'),
             ('item-b', 8, 8, 8000, 8000, 9999, 9999, '2025-12-01', 'company-b', 'loc-b');
  `);

  const response = await f.call('/offline/stock-lots');
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.page_size, 500);
  const expectedIds = f.sqlite.prepare(
    "SELECT id FROM stock_lots WHERE company_id = 'company-a' AND product_id = 'item-a' ORDER BY id"
  ).all().map(row => row.id);
  assert.deepEqual(body.lots, [
    { id: expectedIds[0], product_id: 'item-a', location_id: 'loc-a', qty_remaining_milli: 1500,
      cost_remaining_paise: 3501, received_at: '2026-01-02' },
    { id: expectedIds[1], product_id: 'item-a', location_id: 'loc-a', qty_remaining_milli: 1000,
      cost_remaining_paise: 2200, received_at: '2026-01-01' },
    { id: expectedIds[2], product_id: 'item-a', location_id: 'loc-a', qty_remaining_milli: 0,
      cost_remaining_paise: 0, received_at: '2025-12-01' },
  ]);
  assert.equal(body.next_after_id, null);
});

test('offline FIFO snapshot does not accept the public till credential', async t => {
  const f = fixture(t);
  const response = await f.call('/offline/stock-lots', 'test-token');
  assert.equal(response.status, 401);
  assert.deepEqual(await response.json(), { error: 'unauthorized' });
});

test('offline FIFO snapshot rejects invalid paging cursors', async t => {
  const f = fixture(t);
  const response = await f.call('/offline/stock-lots?after_id=-1');
  assert.equal(response.status, 400);
  assert.equal((await response.json()).error, 'after_id must be a non-negative integer');
});

test('offline FIFO snapshot uses a bounded keyset page and resumes after the last lot id', async t => {
  const f = fixture(t);
  f.sqlite.exec(`
    INSERT INTO products (id, name, price, stock, company_id)
      VALUES ('paged-item', 'Paged', 100, 0, 'company-a');
    INSERT INTO locations (id, company_id, name) VALUES ('paged-location', 'company-a', 'Main');
  `);
  const insert = f.sqlite.prepare(`
    INSERT INTO stock_lots
      (product_id, qty_in, qty_remaining, qty_in_milli, qty_remaining_milli,
       cost_in_paise, cost_remaining_paise, received_at, company_id, location_id)
    VALUES ('paged-item', 1, 1, 1000, 1000, 100, 100, ?, 'company-a', 'paged-location')
  `);
  for (let index = 0; index < 501; index += 1) insert.run(`2026-01-${String(index % 28 + 1).padStart(2, '0')}`);

  const firstResponse = await f.call('/offline/stock-lots');
  assert.equal(firstResponse.status, 200);
  const first = await firstResponse.json();
  assert.equal(first.lots.length, 500);
  assert.equal(first.next_after_id, first.lots.at(-1).id);

  const secondResponse = await f.call(`/offline/stock-lots?after_id=${first.next_after_id}`);
  assert.equal(secondResponse.status, 200);
  const second = await secondResponse.json();
  assert.equal(second.lots.length, 1);
  assert.equal(second.page_size, 500);
  assert.equal(second.lots[0].id > first.next_after_id, true);
  assert.equal(second.next_after_id, null);
});
