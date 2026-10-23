import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';
import { createSession, createEntity, resolveSession } from '../src/userauth.js';

const readMigration = name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8');
// Reviewed migration allowlist. Never load the deferred 0006 draft.
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql', '0009_service_rate_cards.sql',
  '0010_projects_timesheets.sql', '0011_service_posting_foundation.sql',
  '0012_service_billing_gating.sql', '0013_service_invoices.sql',
  '0014_service_receipts.sql', '0015_tds_receipts_26as.sql', '0016_service_wip.sql',
  '0019_parties.sql', '0024_einvoice_evidence.sql', '0025_auth_users_sessions.sql',
  '0026_auth_user_permissions.sql', '0027_entities_roles_memberships.sql',
  '0028_entity_user_permission_overrides.sql', '0029_entity_settings.sql',
  '0030_product_entity_scope.sql', '0031_sales_entity_scope.sql',
  '0032_stock_lot_entity_scope.sql', '0033_voucher_entity_scope.sql',
  '0034_invoice_series_entity_scope.sql', '0035_financial_year_lock_immutability.sql',
].map(readMigration);
const permissionMigration = readMigration('0036_customer_lookup_permission.sql');

function fixture(t, migrate = true) {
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
  sqlite.exec("INSERT INTO auth_users (id, username, password_hash, role) VALUES (1, 'fixture-owner', 'unused', 'owner')");
  // A pre-upgrade snapshot: existing system roles do not yet have customers.read.
  for (const id of [1, 2]) {
    sqlite.prepare('INSERT INTO auth_entities (id, company_id, legal_name, created_by) VALUES (?, ?, ?, 1)')
      .run(id, `company-${id}`, `Entity ${id}`);
    for (const role of ['owner', 'admin', 'sales', 'accountant', 'inventory', 'auditor']) {
      const { lastInsertRowid } = sqlite.prepare(
        'INSERT INTO auth_roles (entity_id, name, role_key, is_system, created_by) VALUES (?, ?, ?, 1, 1)',
      ).run(id, role, role);
      const permission = ['owner', 'admin'].includes(role) ? 'admin.all' : role === 'sales' ? 'sales.create' : 'inventory.read';
      sqlite.prepare('INSERT INTO auth_role_permissions (role_id, permission_code) VALUES (?, ?)')
        .run(lastInsertRowid, permission);
    }
  }
  const applyPermissionMigration = () => {
    sqlite.exec('BEGIN');
    try { sqlite.exec(permissionMigration); sqlite.exec('COMMIT'); }
    catch (error) { sqlite.exec('ROLLBACK'); throw error; }
  };
  if (migrate) applyPermissionMigration();
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: 'fixture-till', POS_ADMIN_TOKEN: 'fixture-admin' };
  const call = async (path = '/customers', { token, method = 'GET', body, headers = {} } = {}) => {
    const h = new Headers(headers);
    if (token) h.set('Authorization', `Bearer ${token}`);
    if (body !== undefined) h.set('Content-Type', 'application/json');
    const before = sqlite.prepare('SELECT total_changes() AS n').get().n;
    const res = await worker.fetch(new Request(`https://fixture.test${path}`, {
      method, headers: h, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
    if (method === 'GET') assert.equal(sqlite.prepare('SELECT total_changes() AS n').get().n, before);
    return res;
  };
  const session = async (role = 'sales', entityId = 1, ttlHours = 12) => {
    const { lastInsertRowid } = sqlite.prepare(
      "INSERT INTO auth_users (username, password_hash, role) VALUES ('user-' || (SELECT COUNT(*) FROM auth_users), 'unused', 'sales')",
    ).run();
    const userId = Number(lastInsertRowid);
    for (const id of [1, 2]) {
      sqlite.prepare(`INSERT INTO auth_entity_memberships (entity_id, user_id, role_id, created_by)
        SELECT ?, ?, id, 1 FROM auth_roles WHERE entity_id = ? AND role_key = ?`).run(id, userId, id, role);
    }
    const issued = await createSession(DB, {
      userId, companyId: entityId ? `company-${entityId}` : 'unassigned', entityId, ttlHours,
    });
    return { ...issued, userId };
  };
  return { sqlite, DB, env, queries, call, session, applyPermissionMigration };
}

function seedParties(f) {
  const insert = f.sqlite.prepare(`INSERT INTO parties
    (id, company_id, code, name, party_type, is_active, phone, gstin, billing_address, credit_limit_paise)
    VALUES (?, ?, ?, ?, ?, ?, 'PRIVATE', 'PRIVATE', 'PRIVATE', 12345)`);
  for (const row of [
    [10, 'company-1', 'B', 'Alice', 'customer', 1],
    [20, 'company-1', 'A', 'Alice', 'customer', 1],
    [30, 'company-1', 'C', 'Zebra', 'customer', 1],
    [40, 'company-1', 'S', 'Supplier', 'supplier', 1],
    [50, 'company-1', 'I', 'Inactive', 'customer', 0],
    [60, 'company-2', 'B', 'Other entity', 'customer', 1],
    [70, 'default', 'B', 'Legacy customer', 'customer', 1],
  ]) insert.run(...row);
}

const expected = [{ id: 10, code: 'B', name: 'Alice' }, { id: 20, code: 'A', name: 'Alice' }, { id: 30, code: 'C', name: 'Zebra' }];
async function assertCustomers(response, rows = expected) {
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('Cache-Control'), 'no-store');
  assert.deepEqual(await response.json(), rows);
}

for (const role of ['sales', 'owner', 'admin']) {
  test(`selected ${role} reads only active customer id/code/name, never default-company rows`, async t => {
    const f = fixture(t); seedParties(f);
    const { token } = await f.session(role);
    await assertCustomers(await f.call('/customers', { token }));
    await assertCustomers(await f.call('/customers?company_id=company-2&all=1&party_type=supplier&fields=*', {
      token, headers: { 'X-Company-Id': 'company-2', 'X-Entity-Id': '2' },
    }));
  });
}

for (const role of ['accountant', 'inventory', 'auditor']) {
  test(`${role} has no customer access by default`, async t => {
    const f = fixture(t); const { token } = await f.session(role);
    assert.equal((await f.call('/customers?permissions=admin.all', { token })).status, 403);
  });
}

test('missing/invalid credentials return 401; both legacy credentials return 403', async t => {
  const f = fixture(t);
  for (const token of [undefined, 'invalid', 'f'.repeat(64)]) assert.equal((await f.call('/customers', { token })).status, 401);
  for (const token of ['fixture-admin', 'fixture-till']) assert.equal((await f.call('/customers', { token })).status, 403);
});

test('named session must select an entity first, even with a forged company header', async t => {
  const f = fixture(t); const { token } = await f.session('owner', null);
  assert.equal((await f.call('/customers?entity_id=1', { token, headers: { 'X-Company-Id': 'company-1' } })).status, 409);
});

test('the same session follows entity A to B and back without leaking rows', async t => {
  const f = fixture(t); seedParties(f); const { token } = await f.session();
  await assertCustomers(await f.call('/customers', { token }));
  assert.equal((await f.call('/entities/2/select', { token, method: 'POST', body: {} })).status, 200);
  await assertCustomers(await f.call('/customers?company_id=company-1', { token }), [{ id: 60, code: 'B', name: 'Other entity' }]);
  assert.equal((await f.call('/entities/1/select', { token, method: 'POST', body: {} })).status, 200);
  await assertCustomers(await f.call('/customers', { token }));
});

for (const state of ['revoked', 'expired', 'disabled-user', 'disabled-membership', 'disabled-role']) {
  test(`${state} session cannot query customer data`, async t => {
    const f = fixture(t); const { token, userId } = await f.session();
    if (state === 'revoked') f.sqlite.prepare('UPDATE auth_sessions SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = ?').run(userId);
    if (state === 'expired') f.sqlite.prepare("UPDATE auth_sessions SET expires_at = '2000-01-01T00:00:00Z' WHERE user_id = ?").run(userId);
    if (state === 'disabled-user') f.sqlite.prepare('UPDATE auth_users SET is_active = 0 WHERE id = ?').run(userId);
    if (state === 'disabled-membership') f.sqlite.prepare('UPDATE auth_entity_memberships SET is_active = 0 WHERE user_id = ?').run(userId);
    if (state === 'disabled-role') f.sqlite.exec("UPDATE auth_roles SET is_active = 0 WHERE role_key = 'sales'");
    f.queries.length = 0;
    assert.equal((await f.call('/customers', { token })).status, 401);
    assert.ok(!f.queries.some(sql => /FROM parties/i.test(sql)));
  });
}

for (const state of ['disabled-entity', 'mismatched-company']) {
  test(`${state} is rejected before reading parties`, async t => {
    const f = fixture(t); const { token, userId } = await f.session('owner');
    if (state === 'disabled-entity') f.sqlite.exec('UPDATE auth_entities SET is_active = 0 WHERE id = 1');
    else f.sqlite.prepare("UPDATE auth_sessions SET company_id = 'company-2' WHERE user_id = ?").run(userId);
    f.queries.length = 0;
    assert.equal((await f.call('/customers', { token })).status, 403);
    assert.ok(!f.queries.some(sql => /FROM parties/i.test(sql)));
  });
}

test('per-user revocation is effective immediately and only in its entity', async t => {
  const f = fixture(t); seedParties(f); const { token, userId } = await f.session();
  await assertCustomers(await f.call('/customers', { token }));
  f.sqlite.prepare(`INSERT INTO auth_entity_user_permission_overrides (entity_id, user_id, permission_code, effect)
    VALUES (1, ?, 'customers.read', 'revoke')`).run(userId);
  assert.equal((await f.call('/customers', { token })).status, 403);
  await f.call('/entities/2/select', { token, method: 'POST', body: {} });
  await assertCustomers(await f.call('/customers', { token }), [{ id: 60, code: 'B', name: 'Other entity' }]);
});

test('custom role can be explicitly granted lookup without gaining write or admin permissions', async t => {
  const f = fixture(t); seedParties(f);
  const owner = await f.session('owner'); const clerk = await f.session('accountant');
  const created = await f.call('/auth/roles', {
    token: owner.token, method: 'POST', body: { name: 'Customer lookup only', permissions: ['customers.read'] },
  });
  assert.equal(created.status, 201);
  const { role } = await created.json();
  assert.deepEqual(role.permissions, ['customers.read']);
  f.sqlite.prepare('UPDATE auth_entity_memberships SET role_id = ? WHERE entity_id = 1 AND user_id = ?').run(role.id, clerk.userId);
  await assertCustomers(await f.call('/customers', { token: clerk.token }));
  assert.equal((await f.call('/items', { token: clerk.token, method: 'POST', body: {} })).status, 403);
  assert.equal((await f.call('/auth/users', { token: clerk.token })).status, 403);
  await f.call('/entities/2/select', { token: clerk.token, method: 'POST', body: {} });
  assert.equal((await f.call('/customers', { token: clerk.token })).status, 403);
});

test('empty lookup is an empty array and does not introduce party write APIs', async t => {
  const f = fixture(t); const { token } = await f.session();
  await assertCustomers(await f.call('/customers', { token }), []);
  for (const path of ['/customers', '/parties']) {
    assert.equal((await f.call(path, { token, method: 'POST', body: {} })).status, 404);
  }
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM voucher_lines').get().n, 0);
});

test('permission migration backfills only system Sales roles and is repeatable without posting', t => {
  const f = fixture(t, false);
  f.sqlite.exec("INSERT INTO auth_roles (entity_id, name, role_key, is_system) VALUES (1, 'Custom Sales', 'sales', 0)");
  const beforeParties = f.sqlite.prepare('SELECT * FROM parties').all();
  const beforeAccounts = f.sqlite.prepare('SELECT * FROM accounts ORDER BY code').all();
  f.applyPermissionMigration();
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM auth_permissions WHERE code = 'customers.read'").get().n, 1);
  const grants = () => f.sqlite.prepare(`SELECT r.entity_id, r.role_key, r.is_system
    FROM auth_roles r JOIN auth_role_permissions p ON p.role_id = r.id
    WHERE p.permission_code = 'customers.read' ORDER BY r.entity_id`).all();
  const expectedGrants = [{ entity_id: 1, role_key: 'sales', is_system: 1 }, { entity_id: 2, role_key: 'sales', is_system: 1 }];
  assert.deepEqual(grants().map(row => ({ ...row })), expectedGrants);
  const audit = () => f.sqlite.prepare("SELECT * FROM auth_audit_events WHERE action = 'role.permission.migrated' ORDER BY id").all();
  const firstAudit = audit();
  assert.equal(firstAudit.length, 2);
  assert.deepEqual(firstAudit.map(row => row.company_id), ['company-1', 'company-2']);
  for (const row of firstAudit) {
    assert.equal(row.actor_user_id, null);
    assert.equal(JSON.parse(row.before_json).granted, 0);
    assert.equal(JSON.parse(row.after_json).granted, 1);
    assert.equal(JSON.parse(row.after_json).migration, '0036_customer_lookup_permission.sql');
  }
  f.applyPermissionMigration();
  assert.deepEqual(grants().map(row => ({ ...row })), expectedGrants);
  assert.deepEqual(audit(), firstAudit);
  assert.deepEqual(f.sqlite.prepare('SELECT * FROM parties').all(), beforeParties);
  assert.deepEqual(f.sqlite.prepare('SELECT * FROM accounts ORDER BY code').all(), beforeAccounts);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM voucher_lines').get().n, 0);
});

test('migration preserves previously recorded per-user revocations', async t => {
  const f = fixture(t, false); const { token, userId } = await f.session();
  f.sqlite.exec("INSERT INTO auth_permissions (code) VALUES ('customers.read')");
  f.sqlite.prepare(`INSERT INTO auth_entity_user_permission_overrides (entity_id, user_id, permission_code, effect)
    VALUES (1, ?, 'customers.read', 'revoke')`).run(userId);
  f.applyPermissionMigration();
  assert.equal(f.sqlite.prepare("SELECT effect FROM auth_entity_user_permission_overrides WHERE user_id = ?").get(userId).effect, 'revoke');
  assert.equal((await f.call('/customers', { token })).status, 403);
});

test('new entities seed the approved Sales lookup permission after migration', async t => {
  const f = fixture(t);
  const entity = await createEntity(f.DB, { ownerUserId: 1, legalName: 'New entity' });
  const role = f.sqlite.prepare("SELECT id FROM auth_roles WHERE entity_id = ? AND role_key = 'sales'").get(entity.id);
  assert.ok(f.sqlite.prepare("SELECT 1 FROM auth_role_permissions WHERE role_id = ? AND permission_code = 'customers.read'").get(role.id));
});

test('permission grant failure rolls back catalogue insertion and migration audit events', t => {
  const f = fixture(t, false);
  f.sqlite.exec(`CREATE TEMP TRIGGER fail_customer_grant BEFORE INSERT ON auth_role_permissions
    WHEN NEW.permission_code = 'customers.read' BEGIN SELECT RAISE(ABORT, 'forced grant failure'); END`);
  assert.throws(f.applyPermissionMigration, /forced grant failure/);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM auth_permissions WHERE code = 'customers.read'").get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM auth_audit_events WHERE action = 'role.permission.migrated'").get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM auth_role_permissions WHERE permission_code = 'customers.read'").get().n, 0);
});

test('audit insertion failure prevents the permission backfill', t => {
  const f = fixture(t, false);
  f.sqlite.exec(`CREATE TEMP TRIGGER fail_customer_audit BEFORE INSERT ON auth_audit_events
    WHEN NEW.action = 'role.permission.migrated' BEGIN SELECT RAISE(ABORT, 'forced audit failure'); END`);
  assert.throws(f.applyPermissionMigration, /forced audit failure/);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM auth_permissions WHERE code = 'customers.read'").get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM auth_role_permissions WHERE permission_code = 'customers.read'").get().n, 0);
});

test('disabled roles invalidate both forms of session resolution and the existing auth/me route', async t => {
  const f = fixture(t); const { token } = await f.session();
  assert.ok(await resolveSession(f.DB, token, Date.now(), 'company-1'));
  f.sqlite.exec("UPDATE auth_roles SET is_active = 0 WHERE entity_id = 1 AND role_key = 'sales'");
  assert.equal(await resolveSession(f.DB, token), null);
  assert.equal(await resolveSession(f.DB, token, Date.now(), 'company-1'), null);
  assert.equal((await f.call('/auth/me', { token })).status, 401);
});
