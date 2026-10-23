import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker, { fyLabel } from '../src/index.js';
import { createEntity, createSession } from '../src/userauth.js';
import { trialBalance } from '../src/ledger.js';

// Explicit reviewed allowlist, including unchanged historical party schemas.
// Never load the deferred 0006 migration.
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql', '0009_service_rate_cards.sql',
  '0010_projects_timesheets.sql', '0011_service_posting_foundation.sql',
  '0012_service_billing_gating.sql', '0013_service_invoices.sql',
  '0014_service_receipts.sql', '0015_tds_receipts_26as.sql', '0016_service_wip.sql',
  '0019_parties.sql', '0021_party_invoices.sql', '0024_einvoice_evidence.sql',
  '0025_auth_users_sessions.sql', '0026_auth_user_permissions.sql',
  '0027_entities_roles_memberships.sql', '0028_entity_user_permission_overrides.sql',
  '0029_entity_settings.sql', '0030_product_entity_scope.sql', '0031_sales_entity_scope.sql',
  '0032_stock_lot_entity_scope.sql', '0033_voucher_entity_scope.sql',
  '0034_invoice_series_entity_scope.sql', '0035_financial_year_lock_immutability.sql',
  '0036_customer_lookup_permission.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

async function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  t.after(() => sqlite.close());
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  const hooks = { beforeBatch: null };
  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { return sqlite.prepare(sql).get(...params) ?? null; },
      async run() { return sqlite.prepare(sql).run(...params); },
    };
  }
  const DB = {
    prepare: statement,
    async batch(statements) {
      const before = hooks.beforeBatch;
      hooks.beforeBatch = null;
      if (before) await before();
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const s of statements) results.push(await s.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) { sqlite.exec('ROLLBACK'); throw error; }
    },
  };
  sqlite.exec(`INSERT INTO auth_users (id, username, password_hash, role) VALUES
    (1, 'fixture-owner', 'unused', 'owner'), (2, 'fixture-sales', 'unused', 'sales')`);
  const a = await createEntity(DB, { ownerUserId: 1, legalName: 'Entity A' });
  const b = await createEntity(DB, { ownerUserId: 1, legalName: 'Entity B' });
  for (const [entity, productId] of [[a, 'good-a'], [b, 'good-b']]) {
    sqlite.prepare(`INSERT INTO auth_entity_memberships (entity_id, user_id, role_id, created_by)
      SELECT ?, 2, id, 1 FROM auth_roles WHERE entity_id = ? AND role_key = 'sales'`).run(entity.id, entity.id);
    for (const [key, value] of Object.entries({ price_mode: 'exclusive', round_off_enabled: '0',
      state_code: '19', gst_registration: 'regular', invoice_series: 'A', fy_start: '04-01' })) {
      sqlite.prepare(`INSERT INTO entity_settings (company_id, key, value) VALUES (?, ?, ?)
        ON CONFLICT(company_id, key) DO UPDATE SET value = excluded.value`).run(entity.company_id, key, value);
    }
    sqlite.prepare(`INSERT INTO products (id, name, price, kind, tax_code, gst_rate_bps, unit, company_id)
      VALUES (?, 'Fixture goods', 10000, 'good', '1006', 1800, 'PCS', ?)`).run(productId, entity.company_id);
    sqlite.prepare(`INSERT INTO stock_lots
      (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, company_id)
      VALUES (?, 1, 1, 5000, 5000, ?)`).run(productId, entity.company_id);
  }
  for (const [id, company, type, active] of [
    [10, a.company_id, 'customer', 1], [11, a.company_id, 'customer', 1],
    [12, a.company_id, 'supplier', 1], [13, a.company_id, 'customer', 0],
    [20, b.company_id, 'customer', 1], [30, 'default', 'customer', 1],
  ]) sqlite.prepare(`INSERT INTO parties (id, company_id, code, name, party_type, is_active)
    VALUES (?, ?, ?, 'Fixture party', ?, ?)`).run(id, company, `P${id}`, type, active);
  const { token } = await createSession(DB, { userId: 2, companyId: a.company_id, entityId: a.id });
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: 'fixture-till', POS_ADMIN_TOKEN: 'fixture-admin' };
  const call = (path, { method = 'POST', body, token: bearer = token, headers = {} } = {}) => {
    const h = new Headers(headers);
    if (bearer) h.set('Authorization', `Bearer ${bearer}`);
    if (body !== undefined) h.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://fixture.test${path}`, {
      method, headers: h, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  const payload = (overrides = {}) => ({ client_ref: crypto.randomUUID(), source: 'android', total: 11800,
    items: [{ id: 'good-a', qty: 1 }], payment_mode: 'credit', party_id: 10, ...overrides });
  const snapshot = () => Object.fromEntries([
    'sales', 'sale_lines', 'sale_payments', 'stock_lots', 'cogs_allocations', 'vouchers',
    'voucher_lines', 'invoice_series', 'party_invoices', 'auth_audit_events',
  ].map(table => [table, sqlite.prepare(`SELECT * FROM ${table} ORDER BY rowid`).all()]));
  const lock = () => sqlite.prepare(`INSERT INTO financial_year_locks
    (company_id, fy, period_start, period_end, locked_by) VALUES (?, ?, '2000-01-01', '2100-01-01', 1)`)
    .run(a.company_id, fyLabel(new Date(), '04-01'));
  return { sqlite, DB, a, b, token, env, call, payload, snapshot, lock, hooks };
}

async function rejectedWithoutWrites(f, body, status, options = {}) {
  const before = f.snapshot();
  const response = await f.call('/sales', { body, ...options });
  assert.equal(response.status, status, await response.text());
  assert.deepEqual(f.snapshot(), before);
}

test('credit attribution uses the server total and posted voucher date, with no second journal', async t => {
  const f = await fixture(t);
  const body = f.payload({ total: 1, business_date: '2001-01-01', actor_id: 'forged-actor', company_id: f.b.company_id });
  const response = await f.call('/sales', { body, headers: { 'X-Company-Id': f.b.company_id } });
  assert.equal(response.status, 201, await response.text());
  const invoice = f.sqlite.prepare('SELECT * FROM party_invoices WHERE sale_ref = ?').get(body.client_ref);
  assert.ok(invoice, 'the sale must not silently drop the customer');
  assert.equal(invoice.company_id, f.a.company_id);
  assert.equal(invoice.party_id, 10);
  assert.equal(invoice.amount_paise, 11800);
  const voucher = f.sqlite.prepare("SELECT * FROM vouchers WHERE ref = ? AND type = 'sale'").get(body.client_ref);
  assert.equal(invoice.invoice_date, voucher.date.slice(0, 10));
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, 1);
  const lines = f.sqlite.prepare('SELECT account_code, debit_paise, credit_paise FROM voucher_lines ORDER BY account_code').all();
  assert.deepEqual(lines.map(r => [r.account_code, r.debit_paise, r.credit_paise]), [
    ['1100', 11800, 0], ['1200', 0, 5000], ['2100', 0, 900], ['2110', 0, 900],
    ['4000', 0, 10000], ['5000', 5000, 0],
  ]);
  assert.equal((await trialBalance(f.DB, { companyId: f.a.company_id })).net, 0);
  assert.equal((await trialBalance(f.DB, { companyId: f.b.company_id })).totalDebit, 0);
  const audit = f.sqlite.prepare("SELECT * FROM auth_audit_events WHERE action = 'sale.customer.attributed'").all();
  assert.equal(audit.length, 1);
  assert.equal(audit[0].actor_user_id, 2);
  assert.equal(audit[0].company_id, f.a.company_id);
  assert.deepEqual(JSON.parse(audit[0].after_json), { sale_ref: body.client_ref, party_id: 10, amount_paise: 11800 });
  assert.throws(() => f.sqlite.exec("UPDATE vouchers SET narration = 'changed'"), /immutable/);
  assert.throws(() => f.sqlite.exec('UPDATE voucher_lines SET debit_paise = 1'), /immutable/);
  assert.throws(() => f.sqlite.exec('DELETE FROM auth_audit_events'), /immutable/);
});

test('interstate customer credit retains existing IGST posting and balanced trial balance', async t => {
  const f = await fixture(t);
  const response = await f.call('/sales', { body: f.payload({ place_of_supply: '27' }) });
  assert.equal(response.status, 201, await response.text());
  const sale = f.sqlite.prepare("SELECT * FROM sales WHERE company_id = ?").get(f.a.company_id);
  assert.equal(sale.cgst_paise, 0);
  assert.equal(sale.sgst_paise, 0);
  assert.equal(sale.igst_paise, 1800);
  assert.equal(f.sqlite.prepare("SELECT credit_paise FROM voucher_lines WHERE account_code = '2120'").get().credit_paise, 1800);
  assert.equal(f.sqlite.prepare('SELECT amount_paise FROM party_invoices').get().amount_paise, sale.total_paise);
  assert.equal((await trialBalance(f.DB, { companyId: f.a.company_id })).net, 0);
});

for (const includeGoods of [false, true]) {
  test(`${includeGoods ? 'hybrid' : 'service-only'} customer credit attributes exactly the existing Debtors debit`, async t => {
    const f = await fixture(t);
    f.sqlite.prepare(`INSERT INTO products (id, name, price, kind, tax_code, gst_rate_bps, unit, company_id)
      VALUES ('service-a', 'Fixture service', 5000, 'service', '9983', 1800, 'JOB', ?)`).run(f.a.company_id);
    const total = includeGoods ? 17700 : 5900;
    const body = f.payload({ total, items: [
      ...(includeGoods ? [{ id: 'good-a', qty: 1 }] : []), { id: 'service-a', qty: 1 },
    ] });
    const response = await f.call('/sales', { body });
    assert.equal(response.status, 201, await response.text());
    assert.equal(f.sqlite.prepare('SELECT amount_paise FROM party_invoices').get().amount_paise, total);
    assert.equal(f.sqlite.prepare("SELECT debit_paise FROM voucher_lines WHERE account_code = '1100'").get().debit_paise, total);
    assert.equal(f.sqlite.prepare("SELECT credit_paise FROM voucher_lines WHERE account_code = '4100'").get().credit_paise, 5000);
    assert.equal(f.sqlite.prepare("SELECT qty_remaining FROM stock_lots WHERE product_id = 'good-a'").get().qty_remaining, includeGoods ? 0 : 1);
    assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, 1);
    assert.equal((await trialBalance(f.DB, { companyId: f.a.company_id })).net, 0);
  });
}

for (const id of [0, -1, 1.5, '10', true, {}, [], Number.MAX_SAFE_INTEGER + 1]) {
  test(`invalid customer identifier ${JSON.stringify(id)} never posts`, async t => {
    const f = await fixture(t);
    await rejectedWithoutWrites(f, f.payload({ party_id: id }), 400);
  });
}

for (const [id, status] of [[999, 404], [20, 404], [30, 404], [12, 409], [13, 409]]) {
  test(`unknown, foreign, supplier or inactive party ${id} is rejected without posting`, async t => {
    const f = await fixture(t);
    await rejectedWithoutWrites(f, f.payload({ party_id: id }), status);
  });
}

for (const payment_mode of ['cash', 'bank', 'upi', 'card']) {
  test(`${payment_mode} cannot accidentally carry a credit customer link`, async t => {
    const f = await fixture(t);
    await rejectedWithoutWrites(f, f.payload({ payment_mode }), 400);
  });
}

test('mixed settlement cannot attribute the full invoice as unpaid credit', async t => {
  const f = await fixture(t);
  await rejectedWithoutWrites(f, f.payload({ payment_mode: undefined, payments: [
    { payment_mode: 'cash', amount_paise: 5900 }, { payment_mode: 'credit', amount_paise: 5900 },
  ] }), 400);
});

test('a single credit settlement can carry the full customer receivable', async t => {
  const f = await fixture(t);
  const body = f.payload({ payment_mode: undefined, payments: [{ payment_mode: 'credit', amount_paise: 11800 }] });
  const response = await f.call('/sales', { body });
  assert.equal(response.status, 201, await response.text());
  assert.equal(f.sqlite.prepare('SELECT amount_paise FROM party_invoices').get().amount_paise, 11800);
});

test('zero server total cannot create a zero customer receivable', async t => {
  const f = await fixture(t);
  f.sqlite.exec("UPDATE products SET price = 0 WHERE id = 'good-a'");
  await rejectedWithoutWrites(f, f.payload({ total: 0 }), 400);
});

for (const token of [null, 'fixture-till', 'fixture-admin']) {
  test(`${token ?? 'missing credentials'} cannot link customer credit`, async t => {
    const f = await fixture(t);
    await rejectedWithoutWrites(f, f.payload(), token === null ? 401 : 403, { token });
  });
}

for (const permission of ['customers.read', 'sales.create']) {
  test(`revoking ${permission} prevents attribution`, async t => {
    const f = await fixture(t);
    f.sqlite.prepare(`INSERT INTO auth_entity_user_permission_overrides
      (entity_id, user_id, permission_code, effect) VALUES (?, 2, ?, 'revoke')`).run(f.a.id, permission);
    await rejectedWithoutWrites(f, f.payload(), 403);
  });
}

test('unselected named session cannot create customer credit', async t => {
  const f = await fixture(t);
  const { token } = await createSession(f.DB, { userId: 2, companyId: 'unassigned', entityId: null });
  await rejectedWithoutWrites(f, f.payload(), 403, { token });
});

for (const state of ['disabled-entity', 'mismatched-company']) {
  test(`${state} cannot accept credit for another context`, async t => {
    const f = await fixture(t);
    if (state === 'disabled-entity') f.sqlite.prepare('UPDATE auth_entities SET is_active = 0 WHERE id = ?').run(f.a.id);
    else f.sqlite.prepare('UPDATE auth_sessions SET company_id = ? WHERE user_id = 2').run(f.b.company_id);
    await rejectedWithoutWrites(f, f.payload(), 403);
  });
}

test('entity B cannot select A customer or replay A credit; its own sale stays isolated', async t => {
  const f = await fixture(t);
  const first = f.payload();
  assert.equal((await f.call('/sales', { body: first })).status, 201);
  assert.equal((await f.call(`/entities/${f.b.id}/select`)).status, 200);
  await rejectedWithoutWrites(f, f.payload({ items: [{ id: 'good-b', qty: 1 }] }), 404);
  await rejectedWithoutWrites(f, first, 404);
  // client_ref is globally unique in the existing schema. A collision with A
  // must not be reported as B's successful duplicate or debit B's customer.
  await rejectedWithoutWrites(f, { ...first, party_id: 20, items: [{ id: 'good-b', qty: 1 }] }, 500);
  const response = await f.call('/sales', { body: f.payload({ party_id: 20, items: [{ id: 'good-b', qty: 1 }] }) });
  assert.equal(response.status, 201, await response.text());
  const rows = f.sqlite.prepare('SELECT company_id, party_id, amount_paise FROM party_invoices ORDER BY id').all();
  assert.deepEqual(rows.map(r => [r.company_id, r.party_id, r.amount_paise]), [
    [f.a.company_id, 10, 11800], [f.b.company_id, 20, 11800],
  ]);
  for (const companyId of [f.a.company_id, f.b.company_id]) {
    const balance = await trialBalance(f.DB, { companyId });
    assert.equal(balance.net, 0);
    assert.equal(balance.accounts.find(row => row.code === '1100').debit_paise, 11800);
  }
});

test('identical retry after sold-out stock, deactivated customer and FY lock returns original success', async t => {
  const f = await fixture(t);
  const body = f.payload();
  assert.equal((await f.call('/sales', { body })).status, 201);
  f.sqlite.exec('UPDATE parties SET is_active = 0 WHERE id = 10');
  f.lock();
  const before = f.snapshot();
  const retry = await f.call('/sales', { body });
  assert.equal(retry.status, 200);
  assert.deepEqual(await retry.json(), { ok: true, duplicate: true });
  assert.deepEqual(f.snapshot(), before);
});

for (const party_id of [11, null, undefined]) {
  test(`retry cannot change or remove original customer (${party_id})`, async t => {
    const f = await fixture(t);
    const body = f.payload();
    assert.equal((await f.call('/sales', { body })).status, 201);
    await rejectedWithoutWrites(f, { ...body, party_id }, 409);
  });
}

test('an already posted unlinked sale cannot be retroactively assigned a customer', async t => {
  const f = await fixture(t);
  const body = f.payload({ party_id: undefined });
  assert.equal((await f.call('/sales', { body })).status, 201);
  await rejectedWithoutWrites(f, { ...body, party_id: 10 }, 409);
});

for (const winner of [10, 11]) {
  test(`racing retry compares committed customer ${winner}, not just client_ref`, async t => {
    const f = await fixture(t);
    const body = f.payload();
    let committed;
    f.hooks.beforeBatch = async () => {
      assert.equal((await f.call('/sales', { body: { ...body, party_id: winner } })).status, 201);
      committed = f.snapshot();
    };
    const response = await f.call('/sales', { body });
    assert.equal(response.status, winner === 10 ? 200 : 409, await response.text());
    assert.deepEqual(f.snapshot(), committed);
    assert.equal(f.sqlite.prepare('SELECT party_id FROM party_invoices').get().party_id, winner);
  });
}

test('pre-existing financial year lock rejects the whole customer sale', async t => {
  const f = await fixture(t);
  f.lock();
  await rejectedWithoutWrites(f, f.payload(), 423);
});

test('financial year locked after planning still rolls back the batch', async t => {
  const f = await fixture(t);
  f.hooks.beforeBatch = f.lock;
  await rejectedWithoutWrites(f, f.payload(), 423);
});

for (const kind of ['attribution', 'audit']) {
  test(`${kind} failure rolls back numbering, stock, attribution and journal`, async t => {
    const f = await fixture(t);
    const table = kind === 'attribution' ? 'party_invoices' : 'auth_audit_events';
    const when = kind === 'audit' ? "WHEN NEW.action = 'sale.customer.attributed'" : '';
    f.sqlite.exec(`CREATE TEMP TRIGGER fail_attribution BEFORE INSERT ON ${table} ${when}
      BEGIN SELECT RAISE(ABORT, 'forced attribution failure'); END`);
    await rejectedWithoutWrites(f, f.payload(), 500);
    f.sqlite.exec('DROP TRIGGER fail_attribution');
    assert.equal((await f.call('/sales', { body: f.payload() })).status, 201);
    assert.equal(f.sqlite.prepare('SELECT last_no FROM invoice_series WHERE company_id = ?').get(f.a.company_id).last_no, 1);
  });
}

for (const state of ['inactive-customer', 'supplier', 'foreign-customer', 'disabled-entity']) {
  test(`${state} change between validation and batch never leaves an unattributed sale`, async t => {
    const f = await fixture(t);
    f.hooks.beforeBatch = () => {
      if (state === 'inactive-customer') f.sqlite.exec('UPDATE parties SET is_active = 0 WHERE id = 10');
      if (state === 'supplier') f.sqlite.exec("UPDATE parties SET party_type = 'supplier' WHERE id = 10");
      if (state === 'foreign-customer') f.sqlite.prepare('UPDATE parties SET company_id = ? WHERE id = 10').run(f.b.company_id);
      if (state === 'disabled-entity') f.sqlite.prepare('UPDATE auth_entities SET is_active = 0 WHERE id = ?').run(f.a.id);
    };
    await rejectedWithoutWrites(f, f.payload(), 409);
  });
}

test('unlinked cash sales remain compatible and create no attribution or customer audit', async t => {
  const f = await fixture(t);
  const body = f.payload({ party_id: undefined, payment_mode: 'cash' });
  const response = await f.call('/sales', { body });
  assert.equal(response.status, 201, await response.text());
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM party_invoices').get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM auth_audit_events WHERE action = 'sale.customer.attributed'").get().n, 0);
  assert.equal((await f.call('/sales', { body })).status, 200);
});

test('legacy till credit without party_id keeps its existing posting contract', async t => {
  const f = await fixture(t);
  const body = f.payload({ party_id: undefined, items: [{ id: 'espresso', qty: 1 }], total: 300 });
  const response = await f.call('/sales', { token: 'fixture-till', body });
  assert.equal(response.status, 201, await response.text());
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM party_invoices').get().n, 0);
});
