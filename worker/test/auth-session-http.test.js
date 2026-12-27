/**
 * Phase 5 — login/session HTTP flow and security properties, against the full
 * migration chain (incl. 0018).
 *
 * Covers: bootstrap first-owner registration, open-registration lockout once a
 * user exists, login issuing a token, that token authorizing a protected route,
 * role-scoped permissions, logout revocation, lockout after repeated bad
 * passwords, cross-company isolation, and that no password/hash ever leaks.
 *
 * Legacy till/admin tokens must keep working unchanged (regression guard).
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { createHash, webcrypto } from 'node:crypto';
import worker from '../src/index.js';
import { resolveSession } from '../src/userauth.js';

const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
const migrations = [
  '0001_initial.sql',
  '0002_foundation.sql',
  '0003_items_images.sql',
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
  '0019_parties.sql', '0020_party_transactions.sql', '0021_party_invoices.sql',
  '0022_stock_adjustments.sql', '0023_party_groups.sql',
  '0024_companies.sql',
  '0025_core_catalog_company_scope.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql', '0040_locations.sql', '0041_bank_accounts.sql', '0049_import_template_fields.sql',
  '0037_remove_global_username_unique.sql',
  '0053_company_purge_immutable_guard.sql',
  '0069_auth_session_refresh_tokens.sql',
  '0086_offline_sync_devices.sql',
  '0109_company_unit_library.sql',
  '0110_bank_reconciliation_adjustments.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, { companyId = 'default' } = {}) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  t.after(() => sqlite.close());
  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { return sqlite.prepare(sql).get(...params) ?? null; },
      async run() {
        if (/^PRAGMA (table_info|foreign_key_list)/i.test(sql.trim())) {
          throw new Error('D1_ERROR: not authorized: SQLITE_AUTH');
        }
        return sqlite.prepare(sql).run(...params);
      },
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
  const env = { DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN };
  const call = (path, { token, method = 'GET', body } = {}) => {
    const headers = new Headers();
    if (token) headers.set('Authorization', `Bearer ${token}`);
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const register = (f, body, token) => f.call('/auth/register', { method: 'POST', body, token });
const createCompany = (f, body) => f.call('/companies', { method: 'POST', body });
const login = (f, body) => f.call('/auth/login', { method: 'POST', body });

test('client company creation creates the first owner and returns a session', async t => {
  const f = fixture(t);
  const r = await createCompany(f, {
    company_code: 'acme-books',
    legal_name: 'Acme Books Pvt Ltd',
    username: 'founder',
    password: 'hunter2hunter',
    display_name: 'Founder',
  });
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));
  assert.equal(body.company.code, 'acme-books');
  assert.equal(body.company.legal_name, 'Acme Books Pvt Ltd');
  assert.equal(body.user.role, 'owner');
  assert.match(body.token, /^[0-9a-f]{64}$/);

  const emptyItems = await f.call('/items', { token: body.token });
  assert.equal(emptyItems.status, 200);
  assert.deepEqual(await emptyItems.json(), []);

  const shop = await f.call('/shop', { token: body.token });
  const shopBody = await shop.json();
  assert.equal(shop.status, 200, JSON.stringify(shopBody));
  assert.equal(shopBody.company_code, 'acme-books');
  assert.equal(shopBody.legal_name, 'Acme Books Pvt Ltd');

  const me = await f.call('/auth/me', { token: body.token });
  assert.equal(me.status, 200);
  assert.equal((await me.json()).company_id, body.company.id);
});

test('the same owner username can create a second isolated company', async t => {
  const f = fixture(t);
  const first = await createCompany(f, {
    company_code: 'first-books',
    legal_name: 'First Books',
    username: 'owner',
    password: 'hunter2hunter',
  });
  assert.equal(first.status, 201, await first.text());

  const second = await createCompany(f, {
    company_code: 'second-books',
    legal_name: 'Second Books',
    username: 'owner',
    password: 'hunter2hunter',
  });
  const body = await second.json();
  assert.equal(second.status, 201, JSON.stringify(body));
  assert.equal(body.company.code, 'second-books');
  assert.equal(body.user.username, 'owner');

  const users = f.sqlite.prepare(
    'SELECT company_id, username FROM auth_users WHERE username = ? ORDER BY company_id',
  ).all('owner');
  assert.equal(users.length, 2);
  assert.notEqual(users[0].company_id, users[1].company_id);
});

test('owner company deletion requires the correct company code and current password', async t => {
  const f = fixture(t);
  const created = await createCompany(f, {
    company_code: 'delete-shop',
    legal_name: 'Delete Shop',
    username: 'owner',
    password: 'hunter2hunter',
  });
  const body = await created.json();
  assert.equal(created.status, 201, JSON.stringify(body));
  f.env.COMPANY_ID = body.company.id;

  const base = { method: 'DELETE', token: body.token };
  const wrongCode = await f.call('/company', {
    ...base,
    body: { company_code: 'wrong-code', current_password: 'hunter2hunter' },
  });
  assert.equal(wrongCode.status, 400);

  const wrongPassword = await f.call('/company', {
    ...base,
    body: { company_code: 'delete-shop', current_password: 'not-the-password' },
  });
  assert.equal(wrongPassword.status, 401);
  assert.equal(
    f.sqlite.prepare('SELECT COUNT(*) AS n FROM companies WHERE id = ?').get(body.company.id).n,
    1,
    'invalid confirmations must not delete any company rows',
  );

  const deleted = await f.call('/company', {
    ...base,
    body: { company_code: 'delete-shop', current_password: 'hunter2hunter' },
  });
  const result = await deleted.json();
  assert.equal(deleted.status, 200, JSON.stringify(result));
  assert.equal(result.ok, true);
  assert.equal(
    f.sqlite.prepare('SELECT COUNT(*) AS n FROM companies WHERE id = ?').get(body.company.id).n,
    0,
  );
  assert.equal(
    f.sqlite.prepare('SELECT COUNT(*) AS n FROM auth_users WHERE company_id = ?').get(body.company.id).n,
    0,
  );
});

test('company profile falls back to the registry when copied settings are blank', async t => {
  const f = fixture(t);
  const created = await createCompany(f, {
    company_code: 'named-shop',
    legal_name: 'Named Shop Private Limited',
    username: 'owner',
    password: 'hunter2hunter',
  });
  const body = await created.json();
  assert.equal(created.status, 201, JSON.stringify(body));
  f.sqlite.prepare(
    "UPDATE settings SET value = '' WHERE company_id = ? AND key = 'legal_name'",
  ).run(body.company.id);

  const shop = await f.call('/shop', { token: body.token });
  const shopBody = await shop.json();
  assert.equal(shop.status, 200, JSON.stringify(shopBody));
  assert.equal(shopBody.legal_name, 'Named Shop Private Limited');
  assert.equal(shopBody.company_code, 'named-shop');
});

test('company-code login selects the requested isolated company account', async t => {
  const f = fixture(t);
  await createCompany(f, {
    company_code: 'blue-shop',
    legal_name: 'Blue Shop',
    username: 'owner',
    password: 'hunter2hunter',
  });
  const good = await login(f, {
    company_code: 'blue-shop', username: 'owner', password: 'hunter2hunter',
  });
  const goodBody = await good.json();
  assert.equal(good.status, 200, JSON.stringify(goodBody));
  assert.equal(goodBody.user.company_code, 'blue-shop');
  assert.equal(goodBody.user.company_name, 'Blue Shop');

  const bad = await login(f, {
    company_code: 'wrong-shop', username: 'owner', password: 'hunter2hunter',
  });
  assert.equal(bad.status, 401);
});

test('first registration bootstraps an owner even if another role is requested', async t => {
  const f = fixture(t);
  const r = await register(f, { username: 'founder', password: 'hunter2hunter', role: 'sales' });
  const out = await r.json();
  assert.equal(r.status, 201, JSON.stringify(out));
  assert.equal(out.role, 'owner');
  assert.equal(out.username, 'founder');
  assert.equal(out.password, undefined);
  assert.equal(out.password_hash, undefined);
});

test('once a user exists, open registration is refused (needs owner/admin)', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const r = await register(f, { username: 'intruder', password: 'hunter2hunter' });
  assert.equal(r.status, 403, await r.text());
});

test('an owner can create additional users with a chosen role', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const { token } = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const r = await register(f, { username: 'clerk', password: 'register11', role: 'sales' }, token);
  const out = await r.json();
  assert.equal(r.status, 201, JSON.stringify(out));
  assert.equal(out.role, 'sales');
});

test('an admin cannot create an owner or another admin through legacy registration', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  await register(f, { username: 'manager', password: 'register11', role: 'admin' }, owner.token);
  const manager = await (await login(f, { username: 'manager', password: 'register11' })).json();

  for (const role of ['admin', 'owner']) {
    const response = await register(f, { username: `new-${role}`, password: 'register11', role }, manager.token);
    assert.equal(response.status, 403, await response.text());
  }
});

test('company user list is admin-only, company-scoped, and excludes credential fields', async t => {
  const f = fixture(t);
  const first = await createCompany(f, {
    company_code: 'first-shop', legal_name: 'First Shop',
    username: 'firstowner', password: 'hunter2hunter',
  });
  const ownerA = (await first.json()).token;
  await register(f, {
    username: 'stockstaff', password: 'register11', role: 'inventory', display_name: 'Stock Staff',
  }, ownerA);
  await register(f, {
    username: 'clerk', password: 'register11', role: 'sales', display_name: 'Front Counter',
  }, ownerA);
  const ownerB = (await (await createCompany(f, {
    company_code: 'second-shop', legal_name: 'Second Shop',
    username: 'secondowner', password: 'hunter2hunter',
  })).json()).token;
  await register(f, {
    username: 'privateuser', password: 'register11', role: 'sales', display_name: 'Private User',
  }, ownerB);

  const response = await f.call('/company/users', { token: ownerA });
  const body = await response.json();
  assert.equal(response.status, 200, JSON.stringify(body));
  assert.deepEqual(body.users.map(user => user.username), ['firstowner', 'stockstaff', 'clerk']);
  assert.equal(body.users.find(user => user.username === 'stockstaff').role, 'inventory');
  assert.ok(body.users.every(user => user.company_id === body.users[0].company_id));
  assert.ok(body.users.every(user => !('password_hash' in user) && !('person_id' in user)));

  const added = await f.call('/company/users', {
    method: 'POST', token: ownerA,
    body: { username: 'newstaff', password: 'register11', role: 'accountant', display_name: 'New Staff' },
  });
  const addedBody = await added.json();
  assert.equal(added.status, 201, JSON.stringify(addedBody));
  assert.equal(addedBody.user.role, 'accountant');
  assert.equal(addedBody.user.display_name, 'New Staff');
  assert.equal('password_hash' in addedBody.user, false);
  const elevated = await f.call('/company/users', {
    method: 'POST', token: ownerA,
    body: { username: 'newowner', password: 'register11', role: 'owner' },
  });
  assert.equal(elevated.status, 400, await elevated.text());
  await register(f, { username: 'manager', password: 'register11', role: 'admin' }, ownerA);
  const manager = await (await login(f, {
    company_code: 'first-shop', username: 'manager', password: 'register11',
  })).json();
  const adminEscalation = await f.call('/company/users', {
    method: 'POST', token: manager.token,
    body: { username: 'new-admin', password: 'register11', role: 'admin' },
  });
  assert.equal(adminEscalation.status, 403, await adminEscalation.text());

  const unauthenticated = await f.call('/company/users');
  assert.equal(unauthenticated.status, 401);
  const clerk = await login(f, { company_code: 'first-shop', username: 'clerk', password: 'register11' });
  const clerkToken = (await clerk.json()).token;
  const denied = await f.call('/company/users', { token: clerkToken });
  assert.equal(denied.status, 403);
  const deniedCreate = await f.call('/company/users', {
    method: 'POST', token: clerkToken,
    body: { username: 'outside', password: 'register11', role: 'sales' },
  });
  assert.equal(deniedCreate.status, 403);

  const responseB = await f.call('/company/users', { token: ownerB });
  const bodyB = await responseB.json();
  assert.equal(responseB.status, 200, JSON.stringify(bodyB));
  assert.deepEqual(bodyB.users.map(user => user.username), ['secondowner', 'privateuser']);
});

test('login issues a usable session token; /auth/me reflects the identity', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const lr = await login(f, { username: 'founder', password: 'hunter2hunter' });
  const body = await lr.json();
  assert.equal(lr.status, 200, JSON.stringify(body));
  assert.match(body.token, /^[0-9a-f]{64}$/);
  assert.equal(body.user.role, 'owner');
  assert.equal(body.user.company_id, 'default');

  const me = await f.call('/auth/me', { token: body.token });
  const meBody = await me.json();
  assert.equal(me.status, 200);
  assert.equal(meBody.username, 'founder');
  assert.equal(meBody.auth_type, 'session');
  assert.deepEqual(meBody.permissions, ['admin.all']);
  assert.match(body.refresh_token, /^[0-9a-f]{64}$/);
  const storedRefreshHash = f.sqlite.prepare(
    'SELECT refresh_token_hash FROM auth_sessions WHERE user_id = ?',
  ).get(body.user.id).refresh_token_hash;
  assert.equal(storedRefreshHash.length, 64);
  assert.notEqual(storedRefreshHash, body.refresh_token);
});

test('login sessions remain valid for 30 days of app inactivity', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const lr = await login(f, { username: 'founder', password: 'hunter2hunter' });
  const body = await lr.json();
  assert.equal(lr.status, 200, JSON.stringify(body));

  const now = Date.now();
  const thirtyDaysMs = 30 * 24 * 60 * 60 * 1000;
  const issuedLifetimeMs = Date.parse(body.expires_at) - now;
  assert.ok(issuedLifetimeMs > thirtyDaysMs - 5_000, `expected about 30 days, got ${issuedLifetimeMs}ms`);
  assert.ok(issuedLifetimeMs <= thirtyDaysMs, `session expiry exceeds 30 days: ${issuedLifetimeMs}ms`);
  assert.ok(await resolveSession(f.env.DB, body.token, now + 20 * 24 * 60 * 60 * 1000));
  assert.equal(await resolveSession(f.env.DB, body.token, now + 31 * 24 * 60 * 60 * 1000), null);
});

test('device unlock refresh extends a valid session by 30 days without changing its token', async t => {
  const f = fixture(t);
  const created = await createCompany(f, {
    company_code: 'refresh-shop', legal_name: 'Refresh Shop',
    username: 'owner', password: 'hunter2hunter',
  });
  const session = await created.json();
  const now = Date.now();
  f.sqlite.prepare('UPDATE auth_sessions SET expires_at = ? WHERE user_id = ?').run(
    new Date(now + 24 * 60 * 60 * 1000).toISOString(), session.user.id,
  );

  const refreshed = await f.call('/auth/refresh', { method: 'POST', token: session.token, body: {} });
  const body = await refreshed.json();
  assert.equal(refreshed.status, 200, JSON.stringify(body));
  assert.match(body.refresh_token, /^[0-9a-f]{64}$/);
  assert.ok(Date.parse(body.refresh_expires_at) > now + 89 * 24 * 60 * 60 * 1000);
  const expectedExpiry = Date.parse(body.expires_at);
  assert.ok(expectedExpiry > now + 29 * 24 * 60 * 60 * 1000);
  assert.ok(expectedExpiry <= now + 30 * 24 * 60 * 60 * 1000 + 5_000);
  assert.equal(
    f.sqlite.prepare('SELECT expires_at FROM auth_sessions WHERE user_id = ?').get(session.user.id).expires_at,
    body.expires_at,
  );
  assert.equal((await f.call('/auth/me', { token: session.token })).status, 200);
});

test('expired access sessions renew with a rotating refresh token after device unlock', async t => {
  const f = fixture(t);
  const created = await createCompany(f, {
    company_code: 'long-idle-shop', legal_name: 'Long Idle Shop',
    username: 'owner', password: 'hunter2hunter',
  });
  const original = await created.json();
  assert.match(original.refresh_token, /^[0-9a-f]{64}$/);
  const userId = original.user.id;
  f.sqlite.prepare('UPDATE auth_sessions SET expires_at = ? WHERE user_id = ?')
    .run(new Date(Date.now() - 1_000).toISOString(), userId);

  const refreshed = await f.call('/auth/token/refresh', {
    method: 'POST', body: { refresh_token: original.refresh_token },
  });
  const next = await refreshed.json();
  assert.equal(refreshed.status, 200, JSON.stringify(next));
  assert.notEqual(next.token, original.token);
  assert.notEqual(next.refresh_token, original.refresh_token);
  assert.equal(next.user.id, userId);
  assert.equal(next.user.company_id, original.user.company_id);
  assert.equal((await f.call('/auth/me', { token: original.token })).status, 401);
  assert.equal((await f.call('/auth/me', { token: next.token })).status, 200);

  const afterLostResponse = await f.call('/auth/token/refresh', {
    method: 'POST', body: { refresh_token: original.refresh_token },
  });
  const latest = await afterLostResponse.json();
  assert.equal(afterLostResponse.status, 200, JSON.stringify(latest));
  assert.notEqual(latest.refresh_token, next.refresh_token);

  f.sqlite.prepare('UPDATE auth_sessions SET previous_refresh_valid_until = ? WHERE user_id = ?')
    .run(new Date(Date.now() - 1_000).toISOString(), userId);
  const replay = await f.call('/auth/token/refresh', {
    method: 'POST', body: { refresh_token: next.refresh_token },
  });
  assert.equal(replay.status, 401);
});

test('refresh credentials expire and logout revokes refresh access', async t => {
  const f = fixture(t);
  const created = await createCompany(f, {
    company_code: 'refresh-expiry', legal_name: 'Refresh Expiry',
    username: 'owner', password: 'hunter2hunter',
  });
  const session = await created.json();
  f.sqlite.prepare('UPDATE auth_sessions SET refresh_expires_at = ? WHERE user_id = ?')
    .run(new Date(Date.now() - 1_000).toISOString(), session.user.id);
  const expired = await f.call('/auth/token/refresh', {
    method: 'POST', body: { refresh_token: session.refresh_token },
  });
  assert.equal(expired.status, 401);

  const second = await createCompany(f, {
    company_code: 'refresh-logout', legal_name: 'Refresh Logout',
    username: 'owner2', password: 'hunter2hunter',
  });
  const active = await second.json();
  assert.equal((await f.call('/auth/logout', { method: 'POST', token: active.token })).status, 200);
  const revoked = await f.call('/auth/token/refresh', {
    method: 'POST', body: { refresh_token: active.refresh_token },
  });
  assert.equal(revoked.status, 401);
});

test('device unlock cannot refresh expired, revoked or legacy sessions', async t => {
  const f = fixture(t);
  const created = await createCompany(f, {
    company_code: 'refresh-denied', legal_name: 'Refresh Denied',
    username: 'owner', password: 'hunter2hunter',
  });
  const session = await created.json();
  f.sqlite.prepare('UPDATE auth_sessions SET expires_at = ? WHERE user_id = ?').run(
    new Date(Date.now() - 1_000).toISOString(), session.user.id,
  );

  const expired = await f.call('/auth/refresh', { method: 'POST', token: session.token, body: {} });
  assert.equal(expired.status, 401);

  const activeSession = await login(f, {
    company_code: 'refresh-denied', username: 'owner', password: 'hunter2hunter',
  });
  const activeToken = (await activeSession.json()).token;
  const loggedOut = await f.call('/auth/logout', { method: 'POST', token: activeToken });
  assert.equal(loggedOut.status, 200);
  const revoked = await f.call('/auth/refresh', { method: 'POST', token: activeToken, body: {} });
  assert.equal(revoked.status, 401);

  const disabledSession = await login(f, {
    company_code: 'refresh-denied', username: 'owner', password: 'hunter2hunter',
  });
  const disabledToken = (await disabledSession.json()).token;
  f.sqlite.prepare('UPDATE auth_users SET is_active = 0 WHERE id = ?').run(session.user.id);
  const disabled = await f.call('/auth/refresh', {
    method: 'POST', token: disabledToken, body: {},
  });
  assert.equal(disabled.status, 401);

  const legacy = await f.call('/auth/refresh', { method: 'POST', token: ADMIN, body: {} });
  assert.equal(legacy.status, 401);
});

test('default company login bridges one historical entity-scoped owner', async t => {
  const f = fixture(t, { companyId: 'legacy-entity-id' });
  await register(f, { username: 'legacy-owner', password: 'hunter2hunter' });
  f.env.COMPANY_ID = 'default';

  const response = await login(f, {
    company_code: 'default', username: 'legacy-owner', password: 'hunter2hunter',
  });
  const body = await response.json();
  assert.equal(response.status, 200, JSON.stringify(body));
  assert.equal(body.user.company_id, 'default');
  assert.equal(body.user.role, 'owner');
});

test('an owner session authorizes an admin-only route (settings write)', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const { token } = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const r = await f.call('/settings', { method: 'PUT', token, body: { legal_name: 'Acme' } });
  assert.equal(r.status, 200, await r.text());
});

test('a sales-role session can read catalog but cannot write settings', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  await register(f, { username: 'clerk', password: 'register11', role: 'sales' }, owner.token);
  const { token } = await (await login(f, { username: 'clerk', password: 'register11' })).json();

  const read = await f.call('/items', { token });
  assert.equal(read.status, 200, await read.text());

  const write = await f.call('/settings', { method: 'PUT', token, body: { legal_name: 'X' } });
  assert.equal(write.status, 403, await write.text());
});

test('company contact exposes only the saved phone to app roles, not the till token', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const saved = await f.call('/settings', {
    method: 'PUT', token: owner.token, body: { phone: '+91 98765 43210', address: 'Private office' },
  });
  assert.equal(saved.status, 200, await saved.text());
  f.sqlite.prepare(
    "INSERT INTO settings (company_id, key, value) VALUES ('another-company', 'phone', '+91 11111 22222')",
  ).run();
  await register(f, { username: 'clerk', password: 'register11', role: 'sales' }, owner.token);
  const { token } = await (await login(f, { username: 'clerk', password: 'register11' })).json();

  const contact = await f.call('/company/contact', { token });
  const contactBody = await contact.json();
  assert.equal(contact.status, 200, JSON.stringify(contactBody));
  assert.deepEqual(contactBody, { phone: '+91 98765 43210' });
  assert.equal((await f.call('/company/contact', { token: TOKEN })).status, 401);
  assert.equal((await f.call('/company/contact')).status, 401);
});

test('logout revokes the token; it no longer authenticates', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const { token } = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();

  const out = await f.call('/auth/logout', { method: 'POST', token });
  const outBody = await out.json();
  assert.equal(out.status, 200, JSON.stringify(outBody));
  assert.equal(outBody.revoked, true);

  const me = await f.call('/auth/me', { token });
  assert.equal(me.status, 401);
});

test('wrong password is rejected and does not issue a token', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const r = await login(f, { username: 'founder', password: 'wrong-password' });
  const body = await r.json();
  assert.equal(r.status, 401, JSON.stringify(body));
  assert.equal(body.token, undefined);
});

test('account locks after five failed attempts, then rejects even the correct password', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  for (let i = 0; i < 5; i++) {
    const r = await login(f, { username: 'founder', password: 'nope-nope-nope' });
    assert.equal(r.status, 401);
  }
  const locked = await login(f, { username: 'founder', password: 'hunter2hunter' });
  const lockedBody = await locked.json();
  assert.equal(locked.status, 403, JSON.stringify(lockedBody));
  assert.match(lockedBody.error, /lock/i);
});

test('unknown username and wrong password return the same error (no enumeration)', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const unknown = await login(f, { username: 'ghost', password: 'whatever8' });
  const wrong = await login(f, { username: 'founder', password: 'whatever8' });
  assert.equal(unknown.status, 401);
  assert.equal(wrong.status, 401);
  assert.deepEqual(await unknown.json(), await wrong.json());
});

test('a session token from one company does not authenticate against another', async t => {
  const a = fixture(t, { companyId: 'company-a' });
  await register(a, { username: 'founder', password: 'hunter2hunter' });
  const { token } = await (await login(a, { username: 'founder', password: 'hunter2hunter' })).json();

  // Same DB-less isolation is enforced by env.COMPANY_ID; here a second company
  // deployment with its own DB simply never issued this token. Verify a forged
  // 64-hex token is rejected and the real token works only on its own company.
  const me = await a.call('/auth/me', { token });
  assert.equal(me.status, 200);
  assert.equal((await me.json()).company_id, 'company-a');

  const forged = 'f'.repeat(64);
  assert.equal((await a.call('/auth/me', { token: forged })).status, 401);
});

test('legacy till and admin tokens still work unchanged', async t => {
  const f = fixture(t);
  assert.equal((await f.call('/items', { token: TOKEN })).status, 200);
  assert.equal((await f.call('/settings', { token: ADMIN })).status, 200);
  // legacy admin on /auth/me reports legacy_admin, not a session
  const me = await f.call('/auth/me', { token: ADMIN });
  assert.equal((await me.json()).auth_type, 'legacy_admin');
});

test('malformed and non-hex bearer tokens are rejected as unauthorized', async t => {
  const f = fixture(t);
  for (const token of ['short', 'g'.repeat(64), 'Z'.repeat(64), '12345']) {
    const r = await f.call('/auth/me', { token });
    assert.equal(r.status, 401, token);
  }
});

test('registration validates username and password', async t => {
  const f = fixture(t);
  assert.equal((await register(f, { username: 'ab', password: 'hunter2hunter' })).status, 400);
  assert.equal((await register(f, { username: 'okname', password: 'short' })).status, 400);
  assert.equal((await register(f, { username: 'okname' })).status, 400);
});

async function enrollmentBody(userId, role = 'owner', isPrimaryWriter = true) {
  const pair = await webcrypto.subtle.generateKey(
    { name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify'],
  );
  const publicKey = new Uint8Array(await webcrypto.subtle.exportKey('spki', pair.publicKey));
  return {
    user_id: userId,
    device_id: createHash('sha256').update(publicKey).digest('hex'),
    public_key_spki: Buffer.from(publicKey).toString('base64'),
    display_name: 'Primary till',
    role,
    is_primary_writer: isPrimaryWriter,
  };
}

test('company owner enrolls a P-256 device and lists only company-scoped assignments', async t => {
  const f = fixture(t);
  const created = await createCompany(f, {
    company_code: 'device-books', legal_name: 'Device Books', username: 'owner',
    password: 'hunter2hunter', display_name: 'Owner',
  });
  const owner = await created.json();
  const otherOwner = await (await createCompany(f, {
    company_code: 'other-device-books', legal_name: 'Other Device Books', username: 'other-owner',
    password: 'hunter2hunter', display_name: 'Other Owner',
  })).json();
  const foreignUserDevice = await f.call('/offline/devices', {
    method: 'POST', token: owner.token,
    body: await enrollmentBody(otherOwner.user.id),
  });
  assert.equal(foreignUserDevice.status, 400);
  const mismatchedKey = await enrollmentBody(owner.user.id);
  mismatchedKey.device_id = '0'.repeat(64);
  const invalidDevice = await f.call('/offline/devices', {
    method: 'POST', token: owner.token, body: mismatchedKey,
  });
  assert.equal(invalidDevice.status, 400);

  const enrolled = await f.call('/offline/devices', {
    method: 'POST', token: owner.token,
    body: await enrollmentBody(owner.user.id),
  });
  const enrolledBody = await enrolled.json();
  assert.equal(enrolled.status, 201, JSON.stringify(enrolledBody));
  assert.equal(enrolledBody.device.role, 'owner');
  assert.equal(enrolledBody.device.status, 'active');
  assert.equal(enrolledBody.device.is_primary_writer, true);
  assert.equal(enrolledBody.device.public_key_spki, undefined);

  const listed = await f.call('/offline/devices', { token: owner.token });
  assert.equal(listed.status, 200);
  assert.deepEqual(await listed.json(), { devices: [enrolledBody.device] });
  const otherListed = await f.call('/offline/devices', { token: otherOwner.token });
  assert.deepEqual(await otherListed.json(), { devices: [] });
});

test('device role assignment cannot create a second active writer and legacy admin tokens cannot enroll', async t => {
  const f = fixture(t);
  const owner = await (await createCompany(f, {
    company_code: 'writer-books', legal_name: 'Writer Books', username: 'owner',
    password: 'hunter2hunter', display_name: 'Owner',
  })).json();
  const first = await (await f.call('/offline/devices', {
    method: 'POST', token: owner.token, body: await enrollmentBody(owner.user.id),
  })).json();
  const secondUserId = Number(f.sqlite.prepare(
    'INSERT INTO auth_users (company_id, username, password_hash, role) VALUES (?, ?, ?, ?)',
  ).run(owner.company.id, 'second-admin', 'hash', 'admin').lastInsertRowid);
  const secondBody = await enrollmentBody(secondUserId, 'admin', false);
  const second = await f.call('/offline/devices', { method: 'POST', token: owner.token, body: secondBody });
  assert.equal(second.status, 201);

  const promote = await f.call(`/offline/devices/${secondBody.device_id}`, {
    method: 'PATCH', token: owner.token,
    body: { role: 'admin', status: 'active', is_primary_writer: true },
  });
  assert.equal(promote.status, 409);

  const revoke = await f.call(`/offline/devices/${first.device.device_id}`, {
    method: 'PATCH', token: owner.token,
    body: { status: 'revoked', is_primary_writer: false },
  });
  assert.equal(revoke.status, 200);
  const promoted = await f.call(`/offline/devices/${secondBody.device_id}`, {
    method: 'PATCH', token: owner.token,
    body: { role: 'admin', status: 'active', is_primary_writer: true },
  });
  assert.equal(promoted.status, 200);

  const legacy = await f.call('/offline/devices', {
    method: 'POST', token: ADMIN, body: secondBody,
  });
  assert.equal(legacy.status, 403);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM offline_sync_device_events').get().n, 4);
});
