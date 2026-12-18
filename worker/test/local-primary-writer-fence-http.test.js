import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const ADMIN = 'admin-token-local-writer-fence';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0025_core_catalog_company_scope.sql', '0026_core_financial_company_scope.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));
const writerFenceMigration = readFileSync(
  new URL('../migrations/0089_local_primary_writer_sales_fence.sql', import.meta.url),
  'utf8',
);

function fixture(t, { writerEventsTable = true } = {}) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  if (writerEventsTable) {
    sqlite.exec('CREATE TABLE offline_sync_device_events (company_id TEXT NOT NULL, after_json TEXT NOT NULL)');
    sqlite.exec(writerFenceMigration);
  }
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
    POS_TOKEN: 'till-token',
    DB: { prepare: sql => statement(sql) },
  };
  const postSale = () => worker.fetch(new Request('https://worker.test/sales', {
    method: 'POST',
    headers: { Authorization: `Bearer ${ADMIN}`, 'Content-Type': 'application/json' },
    body: '{}',
  }), env);
  return { sqlite, postSale };
}

test('legacy Worker sale posting locks permanently after a primary local writer is assigned', async t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events VALUES (?, ?)')
    .run('company-a', JSON.stringify({ is_primary_writer: true, status: 'active' }));
  f.sqlite.prepare('INSERT INTO offline_sync_device_events VALUES (?, ?)')
    .run('company-a', JSON.stringify({ is_primary_writer: false, status: 'revoked' }));

  const response = await f.postSale();
  assert.equal(response.status, 409);
  assert.equal((await response.json()).error, 'local_primary_writer_owns_sales');
  assert.throws(
    () => f.sqlite.prepare('INSERT INTO sales (company_id) VALUES (?)').run('company-a'),
    /local_primary_writer_owns_sales/,
  );
});

test('companies without a local primary writer retain the legacy Worker sale route', async t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events VALUES (?, ?)')
    .run('company-b', JSON.stringify({ is_primary_writer: true, status: 'active' }));

  const response = await f.postSale();
  assert.equal(response.status, 400);
  assert.notEqual((await response.json()).error, 'local_primary_writer_owns_sales');
});

test('pre-device-registry databases keep legacy sales available during migration rollout', async t => {
  const f = fixture(t, { writerEventsTable: false });
  const response = await f.postSale();
  assert.equal(response.status, 400);
  assert.notEqual((await response.json()).error, 'local_primary_writer_owns_sales');
});
