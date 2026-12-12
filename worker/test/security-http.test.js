/**
 * F34/F35 — audit log + primary-admin (ownership) transfer, against 0046.
 *
 * Proves: a transfer re-checks the CALLER's own password (never trusts an
 * open session alone for a role change); a non-owner admin cannot transfer
 * ownership; transferring writes an audit_log row and swaps roles so the
 * old owner becomes admin and the target becomes owner; the till token
 * cannot read the audit log.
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
  '0024_companies.sql',
  '0025_core_catalog_company_scope.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0037_remove_global_username_unique.sql',
  '0038_user_company_links.sql',
  '0046_security.sql',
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

const createCompany = (f, body) => f.call('/companies', { method: 'POST', body });
const register = (f, token, body) => f.call('/auth/register', { method: 'POST', token, body });
const login = (f, body) => f.call('/auth/login', { method: 'POST', body });

async function ownerAndAdmin(f) {
  const owner = await (await createCompany(f, {
    company_code: 'acme', legal_name: 'Acme', username: 'owner', password: 'hunter2hunter',
  })).json();
  const reg = await register(f, owner.token, {
    username: 'deputy', password: 'hunter2deputy', role: 'admin',
  });
  assert.equal(reg.status, 201, await reg.text());
  const deputyLogin = await login(f, { username: 'deputy', password: 'hunter2deputy' });
  const deputy = await deputyLogin.json();
  return { owner, deputy };
}

test('transferring ownership requires the caller\'s own password', async t => {
  const f = fixture(t);
  const { owner, deputy } = await ownerAndAdmin(f);

  const wrong = await f.call('/company/transfer-ownership', {
    method: 'POST', token: owner.token,
    body: { new_owner_user_id: deputy.user.id, current_password: 'wrong-password' },
  });
  assert.equal(wrong.status, 401);

  const ok = await f.call('/company/transfer-ownership', {
    method: 'POST', token: owner.token,
    body: { new_owner_user_id: deputy.user.id, current_password: 'hunter2hunter' },
  });
  const body = await ok.json();
  assert.equal(ok.status, 200, JSON.stringify(body));
});

test('a non-owner admin cannot transfer ownership', async t => {
  const f = fixture(t);
  const { owner, deputy } = await ownerAndAdmin(f);
  const r = await f.call('/company/transfer-ownership', {
    method: 'POST', token: deputy.token,
    body: { new_owner_user_id: owner.user.id, current_password: 'hunter2deputy' },
  });
  assert.equal(r.status, 403);
});

test('transferring swaps roles and writes an audit log entry', async t => {
  const f = fixture(t);
  const { owner, deputy } = await ownerAndAdmin(f);

  const r = await f.call('/company/transfer-ownership', {
    method: 'POST', token: owner.token,
    body: { new_owner_user_id: deputy.user.id, current_password: 'hunter2hunter' },
  });
  assert.equal(r.status, 200, await r.text());

  // node:sqlite rows are null-prototype objects; spread to plain objects so
  // deepEqual (strict mode) compares values, not prototypes.
  const roles = f.sqlite.prepare('SELECT username, role FROM auth_users ORDER BY username').all().map(r => ({ ...r }));
  assert.deepEqual(roles, [
    { username: 'deputy', role: 'owner' },
    { username: 'owner', role: 'admin' },
  ]);

  const audit = f.sqlite.prepare("SELECT action, entity_type FROM audit_log WHERE action = 'company.transfer_ownership'").get();
  assert.equal(audit.action, 'company.transfer_ownership');
  assert.equal(audit.entity_type, 'auth_user');

  const auditRead = await f.call('/audit-log', { token: owner.token });
  const auditBody = await auditRead.json();
  assert.equal(auditRead.status, 200, JSON.stringify(auditBody));
  assert.equal(auditBody[0].action, 'company.transfer_ownership');
});

test('the till token cannot read the audit log', async t => {
  const f = fixture(t);
  const r = await f.call('/audit-log', { token: TOKEN });
  assert.equal(r.status, 401);
});

test('transferring to an unknown user is refused', async t => {
  const f = fixture(t);
  const { owner } = await ownerAndAdmin(f);
  const r = await f.call('/company/transfer-ownership', {
    method: 'POST', token: owner.token,
    body: { new_owner_user_id: 999999, current_password: 'hunter2hunter' },
  });
  assert.equal(r.status, 404);
});
