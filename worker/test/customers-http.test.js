/** Restricted online cashier lookup: real session resolution and SQLite queries. */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';
import { createSession, hashSessionToken } from '../src/userauth.js';

const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
// Explicit existing migration allowlist; never load the deferred 0006 draft.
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
  '0046_security.sql',
  '0055_party_network_invites.sql',
  '0020_party_transactions.sql',
  '0021_party_invoices.sql',
  '0022_stock_adjustments.sql',
  '0023_party_groups.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, companyId = 'shop-a') {
  const sqlite = new DatabaseSync(':memory:');
  t.after(() => sqlite.close());
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  const queries = [];
  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { return sqlite.prepare(sql).get(...params) ?? null; },
      async run() { return sqlite.prepare(sql).run(...params); },
    };
  }
  const DB = {
    prepare(sql) { queries.push(sql); return statement(sql); },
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
  const changes = () => sqlite.prepare('SELECT total_changes() AS n').get().n;
  const call = async (path = '/customers', { token, method = 'GET', body, headers = {} } = {}) => {
    const requestHeaders = new Headers(headers);
    if (token) requestHeaders.set('Authorization', `Bearer ${token}`);
    if (body !== undefined) requestHeaders.set('Content-Type', 'application/json');
    const before = changes();
    const response = await worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers: requestHeaders, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
    assert.equal(changes(), before, `${method} ${path} must perform no database writes`);
    return response;
  };
  const session = async (role = 'sales', tenant = 'shop-a', ttlHours = 12) => {
    const { lastInsertRowid } = sqlite.prepare(
      `INSERT INTO auth_users (company_id, username, password_hash, role)
       VALUES (?, ?, 'unused-session-fixture', ?)`
    ).run(tenant, `${role}-${tenant}`, role);
    const userId = Number(lastInsertRowid);
    const { token } = await createSession(DB, { userId, companyId: tenant, ttlHours });
    return { token, userId };
  };
  return { sqlite, env, queries, call, session };
}

function seedParties(f) {
  // Duplicate names with reverse code order prove that id, not code, breaks ties.
  const insert = f.sqlite.prepare(
    `INSERT INTO parties (id, company_id, code, name, party_type, is_active,
       gstin, phone, email, billing_address, state_code, credit_limit_paise, credit_days,
       opening_balance_paise, opening_balance_dir, opening_balance_as_on, actor_id, business_date)
     VALUES (?, ?, ?, ?, ?, ?, 'PRIVATE-GSTIN', 'PRIVATE-PHONE', 'private@example.test',
       'Private address', '19', 90000, 30, 5000, 'dr', '2026-04-01', 'private-actor', '2026-04-01')`
  );
  for (const row of [
    [30, 'shop-a', 'Z', 'Zebra', 'customer', 1],
    [20, 'shop-a', 'A', 'Alice', 'customer', 1],
    [10, 'shop-a', 'B', 'Alice', 'customer', 1],
    [40, 'shop-a', 'INACTIVE', 'Inactive', 'customer', 0],
    [50, 'shop-a', 'SUP', 'Supplier', 'supplier', 1],
    [60, 'shop-b', 'B', 'Foreign customer', 'customer', 1],
  ]) insert.run(...row);
}

const expected = [
  { id: 10, code: 'B', name: 'Alice' },
  { id: 20, code: 'A', name: 'Alice' },
  { id: 30, code: 'Z', name: 'Zebra' },
];

async function assertList(response, rows = expected) {
  assert.equal(response.status, 200);
  assert.match(response.headers.get('Content-Type'), /application\/json/);
  assert.equal(response.headers.get('Cache-Control'), 'no-store');
  // Exact object equality excludes all contact, tax, credit, balance and tenant fields.
  assert.deepEqual(await response.json(), rows);
}

async function assertDenied(f, options, status, path = '/customers') {
  f.queries.length = 0;
  const response = await f.call(path, options);
  assert.equal(response.status, status);
  assert.equal((await response.json()).error, status === 401 ? 'unauthorized' : 'forbidden');
  assert.ok(f.queries.every(sql => !/\b(?:parties|party_groups|party_transactions|vouchers|voucher_lines)\b/i.test(sql)),
    'denial must happen before reading party or financial data');
}

for (const role of ['sales', 'admin', 'owner']) {
  test(`named ${role} receives only active customer id/code/name in name/id order`, async t => {
    const f = fixture(t);
    seedParties(f);
    const { token } = await f.session(role);
    await assertList(await f.call('/customers', { token }));
    await assertList(await f.call('/customers', { token }));
  });
}

for (const role of ['accountant', 'inventory', 'auditor']) {
  test(`named ${role} cannot read customers or forge the required permission`, async t => {
    const f = fixture(t);
    seedParties(f);
    const { token } = await f.session(role);
    await assertDenied(f, { token }, 403);
    await assertDenied(f, { token, headers: { 'X-Role': 'owner', 'X-Permissions': 'admin.all,customers.read' } },
      403, '/customers?role=owner&permissions=customers.read');
  });
}

for (const [label, token] of [['missing', undefined], ['malformed', 'invalid'], ['unknown', 'f'.repeat(64)]]) {
  test(`${label} credentials return 401`, async t => {
    const f = fixture(t);
    seedParties(f);
    await assertDenied(f, { token }, 401);
  });
}

test('expired sessions return 401', async t => {
  const f = fixture(t);
  seedParties(f);
  const { token } = await f.session('sales', 'shop-a', -1);
  await assertDenied(f, { token }, 401);
});

for (const state of ['revoked', 'disabled']) {
  test(`${state} sessions immediately lose customer access`, async t => {
    const f = fixture(t);
    seedParties(f);
    const { token, userId } = await f.session();
    await assertList(await f.call('/customers', { token }));
    if (state === 'revoked') {
      f.sqlite.prepare('UPDATE auth_sessions SET revoked_at = ? WHERE token_hash = ?')
        .run(new Date().toISOString(), await hashSessionToken(token));
    } else {
      f.sqlite.prepare('UPDATE auth_users SET is_active = 0 WHERE id = ?').run(userId);
    }
    await assertDenied(f, { token }, 401);
  });
}

for (const [label, token] of [['till', TOKEN], ['admin', ADMIN]]) {
  test(`legacy ${label} is explicitly forbidden even with forged session headers`, async t => {
    const f = fixture(t);
    seedParties(f);
    await assertDenied(f, { token }, 403);
    await assertDenied(f, { headers: {
      Authorization: token, 'X-Auth-Type': 'session', 'X-Company-Id': 'shop-a', 'X-Role': 'owner',
    } }, 403);
  });
}

test('query and API-key session tokens cannot replace Authorization', async t => {
  const f = fixture(t);
  seedParties(f);
  const { token } = await f.session();
  await assertDenied(f, {}, 401, `/customers?t=${token}&token=${token}`);
  await assertDenied(f, { headers: { 'X-API-Key': token } }, 401);
});

test('client query/header overrides cannot change company, active/type filters or projection', async t => {
  const f = fixture(t);
  seedParties(f);
  const { token } = await f.session();
  await assertList(await f.call(
    '/customers?company_id=shop-b&companyId=shop-b&party_type=supplier&active=0&is_active=0&all=1&fields=*&sort=id-desc',
    { token, headers: { 'X-Company-Id': 'shop-b', 'Company-Id': 'shop-b', 'X-Tenant-Id': 'shop-b' } },
  ));
});

for (const role of ['sales', 'admin', 'owner']) {
  test(`foreign-company ${role} session in the same database is forbidden`, async t => {
    const f = fixture(t);
    seedParties(f);
    const { token } = await f.session(role, 'shop-b');
    await assertDenied(f, { token }, 403);
    await assertDenied(f, { token, headers: { 'X-Company-Id': 'shop-a' } }, 403, '/customers?company_id=shop-a');
  });
}

test('deployment company controls lookup in a shared fixture database', async t => {
  const f = fixture(t, 'shop-b');
  seedParties(f);
  const { token } = await f.session('sales', 'shop-b');
  await assertList(await f.call('/customers?company_id=shop-a', { token }), [
    { id: 60, code: 'B', name: 'Foreign customer' },
  ]);
});

test('companyIdFor normalization and default also govern session matching', async t => {
  const f = fixture(t, '  shop-a  ');
  seedParties(f);
  const { token } = await f.session();
  await assertList(await f.call('/customers', { token }));
  delete f.env.COMPANY_ID;
  await assertDenied(f, { token }, 403);
  const defaultSession = await f.session('sales', 'default');
  await assertList(await f.call('/customers', { token: defaultSession.token }), []);
});

test('no matching active customers returns an empty JSON array', async t => {
  const f = fixture(t);
  const { token } = await f.session();
  await assertList(await f.call('/customers', { token }), []);
  seedParties(f);
  f.sqlite.prepare("UPDATE parties SET is_active = 0 WHERE company_id = 'shop-a' AND party_type = 'customer'").run();
  await assertList(await f.call('/customers', { token }), []);
});

test('a role change removes lookup access on the existing session', async t => {
  const f = fixture(t);
  seedParties(f);
  const { token, userId } = await f.session();
  await assertList(await f.call('/customers', { token }));
  f.sqlite.prepare("UPDATE auth_users SET role = 'accountant' WHERE id = ?").run(userId);
  await assertDenied(f, { token }, 403);
});

test('sales remains forbidden from all party-management, ledger and settlement routes', async t => {
  const f = fixture(t);
  seedParties(f);
  const { token } = await f.session();
  for (const [method, path] of [
    ['GET', '/parties'], ['GET', '/parties/10'], ['GET', '/parties/10/ledger'],
    ['POST', '/parties'], ['POST', '/parties/import'], ['PATCH', '/parties/10'],
    ['POST', '/parties/10/receipts'], ['POST', '/parties/50/payments'],
    ['GET', '/party-groups'], ['POST', '/party-groups'],
  ]) {
    await assertDenied(f, { token, method, ...(method === 'GET' ? {} : { body: {} }) }, 403, path);
  }
});

test('customer lookup is read-only and exposes no detail or write endpoint', async t => {
  const f = fixture(t);
  seedParties(f);
  const { token } = await f.session();
  await assertList(await f.call('/customers', { token }));
  for (const [method, path] of [
    ['POST', '/customers'], ['PUT', '/customers'], ['PATCH', '/customers'],
    ['DELETE', '/customers'], ['GET', '/customers/10'], ['GET', '/customers/10/ledger'],
  ]) {
    const response = await f.call(path, { token, method });
    assert.equal(response.status, 404, `${method} ${path}`);
  }
  for (const table of ['vouchers', 'voucher_lines', 'sales', 'party_transactions', 'party_invoices']) {
    assert.equal(f.sqlite.prepare(`SELECT COUNT(*) AS n FROM ${table}`).get().n, 0, table);
  }
});
