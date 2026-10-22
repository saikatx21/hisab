/**
 * Project + timesheet capture routes, against the 0010 schema.
 *
 * Capture only: these tests prove the routes validate, scope by company,
 * enforce project/service existence, reject till writes, and — critically —
 * write NOTHING to the ledger. A project uses a human `code` plus an integer
 * id; timesheets reference the integer project id.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql', '0009_service_rate_cards.sql',
  '0010_projects_timesheets.sql', '0011_service_posting_foundation.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, companyId = 'shop-a') {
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
      } catch (error) {
        sqlite.exec('ROLLBACK');
        throw error;
      }
    },
  };
  const env = { DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN };
  const call = (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const makeProject = (f, extra = {}) => f.call('/projects', {
  method: 'POST',
  body: { code: 'ACME-SITE', name: 'ACME Website', budget_paise: 50000000, ...extra },
});

// Resolve a created project's integer id from the DB.
const projectId = (f, code = 'ACME-SITE') =>
  f.sqlite.prepare('SELECT id FROM projects WHERE code = ?').get(code).id;

// --- projects --------------------------------------------------------------

test('a project is created and listed', async t => {
  const f = fixture(t);
  const created = await makeProject(f, { client_ref: 'ACME Corp', start_date: '2026-04-01' });
  assert.equal(created.status, 201, await created.text());

  const list = await (await f.call('/projects')).json();
  const row = list.find(p => p.code === 'ACME-SITE');
  assert.ok(row);
  assert.equal(row.client_ref, 'ACME Corp');
  assert.equal(row.budget_paise, 50000000);
  assert.equal(row.status, 'active');
});

test('a duplicate project code is a 409', async t => {
  const f = fixture(t);
  assert.equal((await makeProject(f)).status, 201);
  assert.equal((await makeProject(f)).status, 409);
});

test('an invalid project status is a 400', async t => {
  const f = fixture(t);
  const r = await makeProject(f, { status: 'paused' });
  assert.equal(r.status, 400, await r.text());
});

test('projects are listable by status', async t => {
  const f = fixture(t);
  await makeProject(f);
  await f.call('/projects', { method: 'POST', body: { code: 'DONE-JOB', name: 'Done', status: 'completed' } });
  const active = await (await f.call('/projects?status=active')).json();
  assert.equal(active.length, 1);
  assert.equal(active[0].code, 'ACME-SITE');
});

test('a project status can be patched', async t => {
  const f = fixture(t);
  await makeProject(f);
  const id = projectId(f);
  const patch = await f.call(`/projects/${id}`, { method: 'PATCH', body: { status: 'completed' } });
  assert.equal(patch.status, 200, await patch.text());
  assert.equal(f.sqlite.prepare('SELECT status FROM projects WHERE id = ?').get(id).status, 'completed');
});

// --- timesheets ------------------------------------------------------------

test('a timesheet entry is captured against a project', async t => {
  const f = fixture(t);
  await makeProject(f);
  const id = projectId(f);
  const r = await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: id, work_date: '2026-05-15', minutes: 90, billable: 1, narration: 'design' },
  });
  assert.equal(r.status, 201, await r.text());

  const list = await (await f.call(`/timesheets?project_id=${id}`)).json();
  assert.equal(list.length, 1);
  assert.equal(list[0].minutes, 90);
  assert.equal(list[0].billable, 1);
  assert.equal(list[0].billed, 0, 'never pre-billed');
});

test('a timesheet against an unknown project is a 404', async t => {
  const f = fixture(t);
  const r = await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: 9999, work_date: '2026-05-15', minutes: 60 },
  });
  assert.equal(r.status, 404, await r.text());
});

test('float minutes are rejected', async t => {
  const f = fixture(t);
  await makeProject(f);
  const id = projectId(f);
  const r = await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: id, work_date: '2026-05-15', minutes: 1.5 },
  });
  assert.equal(r.status, 400, await r.text());
});

test('a service_item_id must be a service item', async t => {
  const f = fixture(t);
  await makeProject(f);
  const id = projectId(f);
  const onGood = await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: id, work_date: '2026-05-15', minutes: 60, service_item_id: 'espresso' },
  });
  assert.ok(onGood.status === 400 || onGood.status === 404, `good id must not attach, got ${onGood.status}`);

  const onService = await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: id, work_date: '2026-05-15', minutes: 60, service_item_id: 'delivery' },
  });
  assert.equal(onService.status, 201, await onService.text());
});

test('a non-billable entry cannot carry a positive rate', async t => {
  const f = fixture(t);
  await makeProject(f);
  const id = projectId(f);
  const r = await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: id, work_date: '2026-05-15', minutes: 60, billable: 0, rate_paise: 500000 },
  });
  assert.equal(r.status, 400, await r.text());
});

test('billable filter splits the list', async t => {
  const f = fixture(t);
  await makeProject(f);
  const id = projectId(f);
  await f.call('/timesheets', { method: 'POST', body: { project_id: id, work_date: '2026-05-15', minutes: 60, billable: 1 } });
  await f.call('/timesheets', { method: 'POST', body: { project_id: id, work_date: '2026-05-16', minutes: 30, billable: 0 } });
  const billable = await (await f.call(`/timesheets?project_id=${id}&billable=1`)).json();
  assert.equal(billable.length, 1);
  assert.equal(billable[0].minutes, 60);
});

test('project budget report compares captured timesheet cost and stays company-scoped', async t => {
  const f = fixture(t, 'shop-a');
  await makeProject(f, { budget_paise: 50000000 });
  const id = projectId(f);
  const timesheet = await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: id, work_date: '2026-05-15', minutes: 90, rate_paise: 1200, billable: 1 },
  });
  assert.equal(timesheet.status, 201, await timesheet.text());

  const report = await f.call('/reports/project-budgets');
  const body = await report.json();
  assert.equal(report.status, 200, JSON.stringify(body));
  assert.equal(body.projects.length, 1);
  assert.equal(body.projects[0].actual_cost_paise, 108000);
  assert.equal(body.projects[0].variance_paise, 49892000);
  assert.equal(body.projects[0].cost_basis.includes('timesheet rate snapshot'), true);

  const other = fixture(t, 'shop-b');
  const otherReport = await (await other.call('/reports/project-budgets')).json();
  assert.deepEqual(otherReport.projects, []);
});

test('project budget report filters captured cost by the requested business dates', async t => {
  const f = fixture(t, 'shop-a');
  await makeProject(f, { budget_paise: 50000000 });
  const id = projectId(f);
  await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: id, work_date: '2026-05-15', minutes: 90, rate_paise: 1200, billable: 1 },
  });
  await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: id, work_date: '2026-06-15', minutes: 30, rate_paise: 1200, billable: 1 },
  });

  const report = await f.call('/reports/project-budgets?from=2026-05-01&to=2026-05-31');
  const body = await report.json();
  assert.equal(report.status, 200, JSON.stringify(body));
  assert.equal(body.period.from, '2026-05-01');
  assert.equal(body.period.to, '2026-05-31');
  assert.equal(body.projects[0].actual_cost_paise, 108000);
  assert.equal(body.projects[0].minutes, 90);
});

test('project budget report rejects malformed or reversed periods', async t => {
  const f = fixture(t);
  for (const query of [
    '?from=2026-02-30&to=2026-03-01',
    '?from=2026-05-02&to=2026-05-01',
  ]) {
    const response = await f.call(`/reports/project-budgets${query}`);
    assert.equal(response.status, 400, await response.text());
  }
});

// --- no posting ------------------------------------------------------------

test('capturing projects and timesheets writes NO ledger entries', async t => {
  const f = fixture(t);
  await makeProject(f);
  const id = projectId(f);
  await f.call('/timesheets', { method: 'POST', body: { project_id: id, work_date: '2026-05-15', minutes: 120, rate_paise: 500000 } });

  const vouchers = f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n;
  const lines = f.sqlite.prepare('SELECT COUNT(*) AS n FROM voucher_lines').get().n;
  assert.equal(vouchers, 0, 'no voucher posted by capture');
  assert.equal(lines, 0, 'no voucher line posted by capture');
});

// --- boundaries ------------------------------------------------------------

test('the till token cannot create a project or timesheet', async t => {
  const f = fixture(t);
  const proj = await f.call('/projects', { token: TOKEN, method: 'POST', body: { code: 'X', name: 'X' } });
  assert.ok(proj.status === 401 || proj.status === 403, `till project write denied, got ${proj.status}`);
  await makeProject(f);
  const id = projectId(f);
  const ts = await f.call('/timesheets', {
    token: TOKEN, method: 'POST',
    body: { project_id: id, work_date: '2026-05-15', minutes: 60 },
  });
  assert.ok(ts.status === 401 || ts.status === 403, `till timesheet write denied, got ${ts.status}`);
});

test('projects are scoped per company', async t => {
  const f = fixture(t, 'shop-a');
  await makeProject(f);
  const id = projectId(f);

  f.env.COMPANY_ID = 'shop-b';
  const projects = await (await f.call('/projects')).json();
  assert.equal(projects.length, 0, 'another company sees no projects');
  // shop-b cannot log time against shop-a's project id.
  const ts = await f.call('/timesheets', { method: 'POST', body: { project_id: id, work_date: '2026-05-15', minutes: 60 } });
  assert.equal(ts.status, 404, 'cannot log time against another company project');
});
