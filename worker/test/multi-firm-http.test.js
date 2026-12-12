/**
 * F44 — multi-firm membership HTTP flow.
 *
 * Covers: linking requires the OTHER company's real password (never trusts
 * username-text equality, which 0037 explicitly allowed to repeat across
 * companies for unrelated owners); linked-companies lists both sides after a
 * link; switch-company issues a fresh session scoped to the target company
 * without re-asking for its password; switching to an unlinked company is
 * rejected; linking to self is rejected.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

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
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: 'test-token', POS_ADMIN_TOKEN: 'admin-token-x' };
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
const linkCompany = (f, token, body) => f.call('/auth/link-company', { method: 'POST', token, body });
const linkedCompanies = (f, token) => f.call('/auth/linked-companies', { token });
const switchCompany = (f, token, body) => f.call('/auth/switch-company', { method: 'POST', token, body });

async function twoOwnedCompanies(f) {
  const a = await createCompany(f, {
    company_code: 'shop-a', legal_name: 'Shop A', username: 'owner', password: 'hunter2hunter',
  });
  const b = await createCompany(f, {
    company_code: 'shop-b', legal_name: 'Shop B', username: 'owner', password: 'hunter2other',
  });
  return { a: await a.json(), b: await b.json() };
}

test('linked-companies initially lists only the caller\'s own company', async t => {
  const f = fixture(t);
  const { a } = await twoOwnedCompanies(f);
  const r = await linkedCompanies(f, a.token);
  const body = await r.json();
  assert.equal(r.status, 200, JSON.stringify(body));
  assert.equal(body.companies.length, 1);
  assert.equal(body.companies[0].company_code, 'shop-a');
  assert.equal(body.companies[0].current, true);
});

test('linking requires the other company\'s real password', async t => {
  const f = fixture(t);
  const { a } = await twoOwnedCompanies(f);

  const wrong = await linkCompany(f, a.token, {
    company_code: 'shop-b', username: 'owner', password: 'wrong-password',
  });
  assert.equal(wrong.status, 401);

  const ok = await linkCompany(f, a.token, {
    company_code: 'shop-b', username: 'owner', password: 'hunter2other',
  });
  const okBody = await ok.json();
  assert.equal(ok.status, 201, JSON.stringify(okBody));
  assert.equal(okBody.company_code, 'shop-b');
});

test('after linking, both sides see both companies', async t => {
  const f = fixture(t);
  const { a } = await twoOwnedCompanies(f);
  await linkCompany(f, a.token, { company_code: 'shop-b', username: 'owner', password: 'hunter2other' });

  const fromA = await (await linkedCompanies(f, a.token)).json();
  const codesFromA = fromA.companies.map(c => c.company_code).sort();
  assert.deepEqual(codesFromA, ['shop-a', 'shop-b']);

  // Log in to B directly (not via switch) and confirm it also sees both.
  const bLogin = await f.call('/auth/login', {
    method: 'POST', body: { company_code: 'shop-b', username: 'owner', password: 'hunter2other' },
  });
  const bToken = (await bLogin.json()).token;
  const fromB = await (await linkedCompanies(f, bToken)).json();
  const codesFromB = fromB.companies.map(c => c.company_code).sort();
  assert.deepEqual(codesFromB, ['shop-a', 'shop-b']);
});

test('switch-company issues a fresh session scoped to the target without its password', async t => {
  const f = fixture(t);
  const { a, b } = await twoOwnedCompanies(f);
  await linkCompany(f, a.token, { company_code: 'shop-b', username: 'owner', password: 'hunter2other' });

  const switched = await switchCompany(f, a.token, { company_id: b.company.id });
  const switchedBody = await switched.json();
  assert.equal(switched.status, 200, JSON.stringify(switchedBody));
  assert.notEqual(switchedBody.token, a.token);
  assert.equal(switchedBody.user.company_code, 'shop-b');

  // The new token actually works against shop-b's own scoped data.
  const me = await f.call('/auth/me', { token: switchedBody.token });
  const meBody = await me.json();
  assert.equal(me.status, 200);
  assert.equal(meBody.company_id, b.company.id);
});

test('switching to an unlinked company is rejected', async t => {
  const f = fixture(t);
  const { b } = await twoOwnedCompanies(f);
  const r = await switchCompany(f, b.token, { company_id: 'some-unrelated-company-id' });
  assert.equal(r.status, 403);
});

test('linking an account to itself is rejected', async t => {
  const f = fixture(t);
  const { a } = await twoOwnedCompanies(f);
  const r = await linkCompany(f, a.token, { company_code: 'shop-a', username: 'owner', password: 'hunter2hunter' });
  assert.equal(r.status, 400);
});

test('relinking the same pair is idempotent, not a duplicate row', async t => {
  const f = fixture(t);
  const { a } = await twoOwnedCompanies(f);
  await linkCompany(f, a.token, { company_code: 'shop-b', username: 'owner', password: 'hunter2other' });
  const again = await linkCompany(f, a.token, { company_code: 'shop-b', username: 'owner', password: 'hunter2other' });
  assert.equal(again.status, 201);

  const rows = f.sqlite.prepare('SELECT COUNT(*) AS n FROM user_company_links').get().n;
  assert.equal(rows, 1);
});

test('link/switch endpoints require a session token, not a legacy till token', async t => {
  const f = fixture(t);
  const noAuth = await linkedCompanies(f, undefined);
  assert.equal(noAuth.status, 401);

  const legacy = await linkedCompanies(f, 'test-token');
  assert.equal(legacy.status, 401);
});
