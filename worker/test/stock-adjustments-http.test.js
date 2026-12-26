/**
 * Stock add/remove adjustments (Phase 6), against 0022.
 *
 * Proves: a stock-in posts Dr Stock / Cr Opening Stock Adjustment and adds a
 * sellable FIFO lot; a stock-out posts Dr Goods Written Off / Cr Stock at the
 * exact FIFO cost and reduces the lot; trial balance stays net 0; the ITC
 * reasons (damage/theft/free_sample/expiry) are refused; a stock-out beyond
 * available stock is a 409; adjustments are idempotent on client_ref; the till
 * token is denied writes.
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
  '0020_party_transactions.sql',
  '0021_party_invoices.sql',
  '0022_stock_adjustments.sql',
  '0050_quantity_milliunits.sql',
  '0051_stock_adjustment_quantity_milli.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0098_company_scoped_voucher_ref.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  sqlite.exec('CREATE TABLE offline_sync_device_events (company_id TEXT NOT NULL, after_json TEXT NOT NULL)');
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
  const call = (path, { token = ADMIN, method = 'GET', body, headers: extraHeaders = {} } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    for (const [key, value] of Object.entries(extraHeaders)) headers.set(key, value);
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const adjust = (f, body, token = ADMIN) =>
  f.call('/stock-adjustments', { method: 'POST', token, body });
const reconcile = (f, csv, batchRef = 'reconcile-batch-1', token = ADMIN, query = '') =>
  f.call(`/stock-adjustments/reconcile${query}`, {
    method: 'POST', token, body: { csv }, headers: { 'X-Batch-Ref': batchRef },
  });

const trialNet = sqlite => {
  const r = sqlite.prepare('SELECT COALESCE(SUM(debit_paise),0) d, COALESCE(SUM(credit_paise),0) c FROM voucher_lines').get();
  return r.d - r.c;
};
const acc = (sqlite, code, col) =>
  sqlite.prepare(`SELECT COALESCE(SUM(${col}),0) v FROM voucher_lines WHERE account_code = ?`).get(code).v;
const onHand = (sqlite, pid) =>
  sqlite.prepare('SELECT COALESCE(SUM(qty_remaining),0) q, COALESCE(SUM(cost_remaining_paise),0) v FROM stock_lots WHERE product_id = ?').get(pid);

// A fresh good with NO seeded stock lots, so quantities are not offset by the
// catalog seed (espresso ships with 100 units in stock_lots).
const PID = 'widget';
function seedGood(f) {
  f.sqlite.prepare(
    "INSERT INTO products (id, name, price, stock, category, kind) VALUES (?, 'Widget', 1000, 0, 'misc', 'good')"
  ).run(PID);
}

// --- stock in ---------------------------------------------------------------

test('a stock-in adjustment posts Dr Stock / Cr 3100 and adds a sellable lot', async t => {
  const f = fixture(t);  seedGood(f);
  const res = await adjust(f, {
    product_id: PID, direction: 'in', qty: 10, cost_paise: 5000,
    reason: 'found', client_ref: 'ADJ-IN-1', txn_date: '2026-04-10',
  });
  assert.equal(res.status, 201, await res.text());
  assert.equal(acc(f.sqlite, '1200', 'debit_paise'), 5000, 'Stock debited');
  assert.equal(acc(f.sqlite, '3100', 'credit_paise'), 5000, 'Stock Adjustment credited');
  assert.equal(trialNet(f.sqlite), 0);
  const stock = onHand(f.sqlite, PID);
  assert.equal(stock.q, 10, 'lot is on hand');
  assert.equal(stock.v, 5000);
});

test('a stock-in with zero or unsafe total cost is rejected before voucher or lot insertion', async t => {
  const f = fixture(t); seedGood(f);
  const lotsBefore = f.sqlite.prepare('SELECT COUNT(*) n FROM stock_lots WHERE product_id = ?').get(PID).n;
  const vouchersBefore = f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n;
  for (const [costPaise, clientRef] of [[0, 'ADJ-IN-ZERO-COST'], [9_007_199_254_740_992, 'ADJ-IN-UNSAFE-COST']]) {
    const res = await adjust(f, {
      product_id: PID, direction: 'in', qty: 10, cost_paise: costPaise,
      reason: 'found', client_ref: clientRef, txn_date: '2026-04-10',
    });
    const body = await res.json();
    assert.equal(res.status, 400, JSON.stringify(body));
    assert.match(body.error, /positive safe integer/);
  }
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_adjustments').get().n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_lots WHERE product_id = ?').get(PID).n, lotsBefore);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, vouchersBefore);
});

// --- stock out --------------------------------------------------------------

test('a stock-out adjustment posts Dr 5100 / Cr Stock at exact FIFO cost', async t => {
  const f = fixture(t);  seedGood(f);
  await adjust(f, { product_id: PID, direction: 'in', qty: 10, cost_paise: 5000, reason: 'found', client_ref: 'IN', txn_date: '2026-04-10' });
  // remove 4 of 10 units costing 5000 total => 4/10 * 5000 = 2000
  const res = await adjust(f, {
    product_id: PID, direction: 'out', qty: 4, reason: 'recount_down', client_ref: 'OUT', txn_date: '2026-04-11',
  });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.cost_paise, 2000, 'exact FIFO cost removed');
  assert.equal(acc(f.sqlite, '5100', 'debit_paise'), 2000, 'Goods Written Off debited');
  assert.equal(acc(f.sqlite, '1200', 'credit_paise'), 2000, 'Stock credited');
  assert.equal(trialNet(f.sqlite), 0);
  const stock = onHand(f.sqlite, PID);
  assert.equal(stock.q, 6, '6 units remain');
  assert.equal(stock.v, 3000);
});

test('a stock-out beyond available stock is a 409 and writes nothing', async t => {
  const f = fixture(t);  seedGood(f);
  await adjust(f, { product_id: PID, direction: 'in', qty: 2, cost_paise: 1000, reason: 'found', client_ref: 'IN2', txn_date: '2026-04-10' });
  const res = await adjust(f, {
    product_id: PID, direction: 'out', qty: 5, reason: 'recount_down', client_ref: 'OUT2', txn_date: '2026-04-11',
  });
  assert.equal(res.status, 409, await res.text());
  // the IN lot is untouched
  assert.equal(onHand(f.sqlite, PID).q, 2);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM stock_adjustments WHERE direction='out'").get().n, 0);
});

test('bulk stock reconciliation removes by FIFO and requires explicit cost for increases', async t => {
  const f = fixture(t); seedGood(f);
  await adjust(f, { product_id: PID, direction: 'in', qty: 10, cost_paise: 5000, reason: 'found', client_ref: 'RECON-SEED', txn_date: '2026-04-10' });

  const preview = await reconcile(f, 'product_id,actual_qty,cost_paise\nwidget,6,', 'reconcile-preview', ADMIN, '?preview=1');
  const previewBody = await preview.json();
  assert.equal(preview.status, 200, JSON.stringify(previewBody));
  assert.equal(previewBody.preview, true);
  assert.equal(previewBody.proposed_items[0].cost_paise, 2000);
  assert.equal(onHand(f.sqlite, PID).q, 10, 'preview must not change inventory');

  const down = await reconcile(f, 'product_id,actual_qty,cost_paise\nwidget,6,');
  const downBody = await down.json();
  assert.equal(down.status, 200, JSON.stringify(downBody));
  assert.equal(onHand(f.sqlite, PID).q, 6, JSON.stringify(downBody));
  assert.equal(onHand(f.sqlite, PID).v, 3000);
  assert.equal(acc(f.sqlite, '5100', 'debit_paise'), 2000);
  const retryDown = await reconcile(f, 'product_id,actual_qty,cost_paise\nwidget,6,', 'reconcile-batch-1');
  assert.equal((await retryDown.json()).unchanged, 1);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_adjustments').get().n, 2, 'retry cannot post a second write-off');

  const increaseMissingCost = await reconcile(f, 'product_id,actual_qty,cost_paise\nwidget,8,', 'missing-cost');
  assert.equal(increaseMissingCost.status, 200);
  assert.equal((await increaseMissingCost.json()).errors[0].error, 'cost_paise is required for an increase');
  assert.equal(onHand(f.sqlite, PID).q, 6, 'no stock moves without an explicit increase cost');

  const upPreview = await reconcile(f, 'product_id,actual_qty,cost_paise\nwidget,8,600', 'reconcile-up-preview', ADMIN, '?preview=1');
  const upPreviewBody = await upPreview.json();
  assert.equal(upPreviewBody.proposed_items[0].cost_paise, 600);
  assert.equal(onHand(f.sqlite, PID).q, 6, 'increase preview must not add a lot');

  const up = await reconcile(f, 'product_id,actual_qty,cost_paise\nwidget,8,600', 'reconcile-up');
  assert.equal(up.status, 200, await up.text());
  assert.equal(onHand(f.sqlite, PID).q, 8);
  assert.equal(onHand(f.sqlite, PID).v, 3600);
  assert.equal(acc(f.sqlite, '1200', 'debit_paise'), 5600);
  assert.equal(trialNet(f.sqlite), 0);
});

test('bulk reconciliation reports duplicate rows and cannot read another company item', async t => {
  const f = fixture(t); seedGood(f);
  f.sqlite.prepare(
    "INSERT INTO products (id, name, price, stock, category, kind, company_id) VALUES ('foreign-widget','Other tenant',1000,0,'misc','good','other-company')"
  ).run();
  const response = await reconcile(
    f,
    'product_id,actual_qty,cost_paise\nwidget,1,100\nwidget,2,200\nforeign-widget,1,100',
    'reconcile-isolation',
  );
  const body = await response.json();
  assert.equal(body.adjusted, 1);
  assert.equal(body.errors.length, 2);
  assert.match(body.errors[0].error, /duplicate/);
  assert.equal(body.errors[1].error, 'unknown item');
  assert.equal(onHand(f.sqlite, PID).q, 1);
  assert.equal(onHand(f.sqlite, 'foreign-widget').q, 0);
});

// --- compliance gate --------------------------------------------------------

test('ITC-reversal reasons (damage/theft/free_sample/expiry) are refused', async t => {
  const f = fixture(t);  seedGood(f);
  await adjust(f, { product_id: PID, direction: 'in', qty: 10, cost_paise: 5000, reason: 'found', client_ref: 'IN3', txn_date: '2026-04-10' });
  for (const reason of ['damage', 'theft', 'free_sample', 'expiry']) {
    const res = await adjust(f, {
      product_id: PID, direction: 'out', qty: 1, reason, client_ref: `BAD-${reason}`, txn_date: '2026-04-11',
    });
    assert.equal(res.status, 409, `${reason} must be refused`);
    const b = await res.json();
    assert.match(b.error, /17\(5\)\(h\)|ITC/, 'cites the ITC-reversal gate');
  }
  // nothing was written off
  assert.equal(acc(f.sqlite, '5100', 'debit_paise'), 0);
});

test('physical shrinkage cannot use the count-correction route without ITC evidence', async t => {
  const f = fixture(t); seedGood(f);
  await adjust(f, { product_id: PID, direction: 'in', qty: 10, cost_paise: 5000,
    reason: 'found', client_ref: 'SHRINK-IN', txn_date: '2026-04-10' });
  const before = onHand(f.sqlite, PID);
  const response = await adjust(f, { product_id: PID, direction: 'out', qty: 1,
    reason: 'shrinkage', client_ref: 'SHRINK-OUT', txn_date: '2026-04-11' });
  assert.equal(response.status, 409, await response.text());
  assert.deepEqual(onHand(f.sqlite, PID), before);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM stock_adjustments WHERE client_ref = 'SHRINK-OUT'").get().n, 0);
  assert.equal(acc(f.sqlite, '5100', 'debit_paise'), 0);
});

test('a reason that does not match the direction is a 400', async t => {
  const f = fixture(t);  seedGood(f);
  // 'found' is an in-reason; using it on an out is rejected
  const res = await adjust(f, {
    product_id: PID, direction: 'out', qty: 1, reason: 'found', client_ref: 'MISM', txn_date: '2026-04-11',
  });
  assert.equal(res.status, 400, await res.text());
});

// --- idempotency & auth -----------------------------------------------------

test('adjustments are idempotent on client_ref; a changed body conflicts', async t => {
  const f = fixture(t);  seedGood(f);
  const body = { product_id: PID, direction: 'in', qty: 10, cost_paise: 5000, reason: 'found', client_ref: 'DUP', txn_date: '2026-04-10' };
  assert.equal((await adjust(f, body)).status, 201);
  const dup = await adjust(f, body);
  assert.equal(dup.status, 200);
  assert.equal((await dup.json()).duplicate, true);
  const conflict = await adjust(f, { ...body, qty: 99 });
  assert.equal(conflict.status, 409);
  // only one adjustment and one lot
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_adjustments').get().n, 1);
  assert.equal(onHand(f.sqlite, PID).q, 10);
});

test('stock adjustment retries conflict when reason, cost, date or narration changes', async t => {
  const f = fixture(t); seedGood(f);
  const body = {
    product_id: PID, direction: 'in', qty: 10, cost_paise: 5000,
    reason: 'found', client_ref: 'DUP-SOURCE', txn_date: '2026-04-10', narration: 'Counted stock',
    actor_id: 'user-a', business_date: '2026-04-10',
  };
  assert.equal((await adjust(f, body)).status, 201);
  for (const changed of [
    { reason: 'recount_up' },
    { cost_paise: 5001 },
    { txn_date: '2026-04-11' },
    { narration: 'Different source note' },
    { actor_id: 'user-b' },
    { business_date: '2026-04-11' },
  ]) {
    const retry = await adjust(f, { ...body, ...changed });
    assert.equal(retry.status, 409, JSON.stringify(changed));
  }
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_adjustments').get().n, 1);
  assert.equal(onHand(f.sqlite, PID).q, 10);
  assert.equal(onHand(f.sqlite, PID).v, 5000);
});

test('stock adjustment client_ref is company-scoped with same-company retry protection', async t => {
  const f = fixture(t); seedGood(f);
  f.sqlite.prepare(
    "INSERT INTO products (id, name, price, stock, category, kind, company_id) VALUES ('other-widget','Other tenant',1000,0,'misc','good','other-company')"
  ).run();
  const body = { product_id: PID, direction: 'in', qty: 10, cost_paise: 5000, reason: 'found', client_ref: 'SHARED-ADJ', txn_date: '2026-04-10' };

  const first = await adjust(f, body);
  assert.equal(first.status, 201, await first.text());
  const firstRetry = await adjust(f, body);
  assert.equal(firstRetry.status, 200);
  assert.equal((await firstRetry.json()).duplicate, true);
  assert.equal((await adjust(f, { ...body, qty: 99 })).status, 409);

  f.env.COMPANY_ID = 'other-company';
  const otherBody = { ...body, product_id: 'other-widget' };
  const other = await adjust(f, otherBody);
  assert.equal(other.status, 201, await other.text());
  const otherRetry = await adjust(f, otherBody);
  assert.equal(otherRetry.status, 200);
  assert.equal((await otherRetry.json()).duplicate, true);
  assert.equal((await adjust(f, { ...otherBody, qty: 99 })).status, 409);

  const sources = f.sqlite.prepare(
    'SELECT company_id, product_id, client_ref, voucher_ref FROM stock_adjustments WHERE client_ref = ? ORDER BY company_id'
  ).all('SHARED-ADJ');
  assert.deepEqual(sources.map(row => [row.company_id, row.product_id]), [
    ['default', PID], ['other-company', 'other-widget'],
  ]);
  assert.equal(f.sqlite.prepare(
    'SELECT COUNT(*) n FROM vouchers WHERE ref = ?'
  ).get('SHARED-ADJ').n, 2);
  for (const source of sources) {
    assert.equal(f.sqlite.prepare(
      'SELECT COUNT(*) n FROM vouchers WHERE company_id = ? AND ref = ?'
    ).get(source.company_id, source.voucher_ref).n, 1);
  }
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_adjustments').get().n, 2);
});

test('a service cannot take a stock adjustment', async t => {
  const f = fixture(t);  seedGood(f);
  // seed a service product
  f.sqlite.prepare("INSERT INTO products (id, name, price, stock, category, kind) VALUES ('svc','Service',0,0,'svc','service')").run();
  const res = await adjust(f, {
    product_id: 'svc', direction: 'in', qty: 1, cost_paise: 100, reason: 'found', client_ref: 'SVC', txn_date: '2026-04-10',
  });
  assert.equal(res.status, 400, await res.text());
});

test('the till token cannot record or list adjustments', async t => {
  const f = fixture(t);  seedGood(f);
  const post = await adjust(f, {
    product_id: PID, direction: 'in', qty: 1, cost_paise: 100, reason: 'found', client_ref: 'T1', txn_date: '2026-04-10',
  }, TOKEN);
  assert.equal(post.status, 401);
  const reconcilePost = await reconcile(f, 'product_id,actual_qty,cost_paise\nwidget,1,100', 'till-reconcile', TOKEN);
  assert.equal(reconcilePost.status, 401);
  // listing is inventory.read, which the till DOES have, so it can read — assert 200
  const list = await f.call('/stock-adjustments', { token: TOKEN });
  assert.equal(list.status, 200);
});

test('GET /stock-adjustments lists and filters by direction', async t => {
  const f = fixture(t);  seedGood(f);
  await adjust(f, { product_id: PID, direction: 'in', qty: 10, cost_paise: 5000, reason: 'found', client_ref: 'L1', txn_date: '2026-04-10' });
  await adjust(f, { product_id: PID, direction: 'out', qty: 2, reason: 'recount_down', client_ref: 'L2', txn_date: '2026-04-11' });
  const all = await (await f.call('/stock-adjustments')).json();
  assert.equal(all.length, 2);
  const outs = await (await f.call('/stock-adjustments?direction=out')).json();
  assert.equal(outs.length, 1);
  assert.equal(outs[0].reason, 'recount_down');
});

test('local primary writer history fences stock adjustment POST but preserves GET history', async t => {
  const f = fixture(t); seedGood(f);
  await adjust(f, { product_id: PID, direction: 'in', qty: 2, cost_paise: 1000, reason: 'found', client_ref: 'BEFORE-WRITER', txn_date: '2026-04-10' });
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', '{"is_primary_writer":true}');

  const post = await adjust(f, {
    product_id: PID, direction: 'in', qty: 1, cost_paise: 500, reason: 'found', client_ref: 'FENCED', txn_date: '2026-04-11',
  });
  const postBody = await post.json();
  assert.equal(post.status, 409, JSON.stringify(postBody));
  assert.deepEqual(postBody, { error: 'local_primary_writer_owns_stock_adjustments' });
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_adjustments').get().n, 1, 'refused POST creates no adjustment');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, 1, 'refused POST creates no voucher');
  assert.equal(onHand(f.sqlite, PID).q, 2, 'refused POST does not change stock');

  const history = await f.call('/stock-adjustments');
  assert.equal(history.status, 200);
  const rows = await history.json();
  assert.equal(rows.length, 1);
  assert.equal(rows[0].client_ref, 'BEFORE-WRITER');

  const preview = await reconcile(f, 'product_id,actual_qty,cost_paise\nwidget,3,1500', 'WRITER-PREVIEW', ADMIN, '?preview=1');
  assert.equal(preview.status, 200, await preview.text());
  const reconcileWrite = await reconcile(f, 'product_id,actual_qty,cost_paise\nwidget,3,1500', 'WRITER-RECONCILE');
  assert.equal(reconcileWrite.status, 409, await reconcileWrite.text());
  assert.equal(onHand(f.sqlite, PID).q, 2, 'reconciliation preview/write do not mutate local-primary company stock');
});

test('stock adjustment POST remains allowed for a different company', async t => {
  const f = fixture(t);
  f.sqlite.prepare(
    "INSERT INTO products (id, name, price, stock, category, kind, company_id) VALUES ('other-widget','Other tenant',1000,0,'misc','good','other-company')"
  ).run();
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', '{"is_primary_writer":true}');
  f.env.COMPANY_ID = 'other-company';

  const post = await adjust(f, {
    product_id: 'other-widget', direction: 'in', qty: 1, cost_paise: 500, reason: 'found', client_ref: 'OTHER-CO', txn_date: '2026-04-11',
  });
  assert.equal(post.status, 201, await post.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM stock_adjustments WHERE company_id = 'other-company'").get().n, 1);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM stock_adjustments WHERE company_id = 'default'").get().n, 0);
});

test('direct D1 stock adjustment insert is fenced only for assigned company', async t => {
  const f = fixture(t); seedGood(f);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', '{"is_primary_writer":true}');
  f.sqlite.exec(readFileSync(new URL('../migrations/0096_local_primary_writer_stock_adjustment_fence.sql', import.meta.url), 'utf8'));

  assert.throws(() => f.sqlite.prepare(
    "INSERT INTO stock_adjustments (company_id, product_id, direction, qty, cost_paise, reason, txn_date, client_ref, voucher_ref) VALUES ('default', 'widget', 'in', 1, 100, 'found', '2026-04-11', 'DIRECT-FENCED', 'DIRECT-FENCED')"
  ).run(), /local_primary_writer_owns_stock_adjustments/);
  f.sqlite.prepare(
    "INSERT INTO products (id, name, price, stock, category, kind, company_id) VALUES ('other-widget','Other tenant',1000,0,'misc','good','other-company')"
  ).run();
  f.sqlite.prepare(
    "INSERT INTO stock_adjustments (company_id, product_id, direction, qty, cost_paise, reason, txn_date, client_ref, voucher_ref) VALUES ('other-company', 'other-widget', 'in', 1, 100, 'found', '2026-04-11', 'DIRECT-OTHER', 'DIRECT-OTHER')"
  ).run();
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_adjustments').get().n, 1);
});
