/** Phase 3 Step 5: hourly over-time accrual and milestone invoice routes. */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';
import { trialBalance } from '../src/ledger.js';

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
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, companyId = 'default') {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  sqlite.exec(
    "INSERT INTO products (id, name, price, stock, category, kind, tax_code, gst_rate_bps, unit) " +
    "VALUES ('consult', 'Consulting', 0, 0, 'services', 'service', '998311', 1800, 'NA')"
  );
  sqlite.exec(
    "INSERT INTO service_gst_rate_history (company_id, product_id, gst_rate_bps, effective_from) " +
    "VALUES ('default', 'consult', 1800, '2026-01-01')"
  );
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
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const confirmFramework = f => f.call('/settings', {
  method: 'PUT', body: { accounting_framework: 'as', accounting_framework_confirmed: '1' },
});

const approveHourly = f => f.call('/service-engagement-types/TM_HOURLY/approve', {
  method: 'POST', body: { approved_by_management: 'MD', approved_by_ca: 'CA Firm LLP' },
});

async function project(f, code = 'TM-1', engagement_type_code = 'TM_HOURLY') {
  const response = await f.call('/projects', {
    method: 'POST',
    body: { code, name: 'Hourly engagement', engagement_type_code },
  });
  assert.equal(response.status, 201, await response.text());
  return f.sqlite.prepare('SELECT id FROM projects WHERE code = ?').get(code).id;
}

async function timesheet(f, projectId, { minutes = 60, rate_paise = 6000, work_date = '2026-05-01' } = {}) {
  const response = await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: projectId, work_date, minutes, billable: true, rate_paise },
  });
  assert.equal(response.status, 201, await response.text());
  return f.sqlite.prepare('SELECT MAX(id) AS id FROM timesheets').get().id;
}

function accrual(f, projectId, client_ref, ids, overrides = {}) {
  return f.call('/service-revenue/accrual', {
    method: 'POST',
    body: {
      client_ref, project_id: projectId, period_end: '2026-05-31',
      timesheet_ids: ids, ...overrides,
    },
  });
}

function milestone(f, projectId, client_ref, overrides = {}) {
  return f.call('/service-milestone-invoices', {
    method: 'POST',
    body: {
      client_ref, project_id: projectId, milestone_ref: 'M-1',
      place_of_supply: '19', invoice_date: '2026-06-01',
      lines: [{ product_id: 'consult', qty: 1, rate_paise: 100000 }],
      ...overrides,
    },
  });
}

function voucher(f, type, ref) {
  const row = f.sqlite.prepare('SELECT id FROM vouchers WHERE type = ? AND ref = ?').get(type, ref);
  assert.ok(row, `${type}/${ref} voucher exists`);
  return f.sqlite.prepare(
    'SELECT account_code, debit_paise, credit_paise FROM voucher_lines WHERE voucher_id = ? ORDER BY id'
  ).all(row.id);
}

function accounts(lines) {
  return Object.fromEntries(lines.map(line => [line.account_code, line]));
}

test('migration adds Step 5 evidence without posting', async t => {
  const f = fixture(t);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, 0);
  assert.ok(f.sqlite.prepare("SELECT 1 FROM pragma_table_info('service_revenue_accruals') WHERE name='earned_paise'").get());
  assert.ok(f.sqlite.prepare("SELECT 1 FROM pragma_table_info('projects') WHERE name='engagement_type_code'").get());
});

test('hourly accrual posts frozen-rate revenue to Unbilled Revenue with no GST', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  const first = await timesheet(f, projectId, { minutes: 60, rate_paise: 6000 });
  const second = await timesheet(f, projectId, { minutes: 30, rate_paise: 10000 });
  const response = await accrual(f, projectId, 'accrual-1', [first, second]);
  const text = await response.text();
  assert.equal(response.status, 201, text);
  assert.deepEqual(JSON.parse(text), {
    ok: true, accrual_ref: 'accrual-1', project_id: projectId, minutes: 90,
    earned_paise: 11000, deferred_released_paise: 0,
    contract_asset_created_paise: 11000,
  });

  const by = accounts(voucher(f, 'service_revenue_accrual', 'accrual-1'));
  assert.equal(by['1110'].debit_paise, 11000);
  assert.equal(by['4100'].credit_paise, 11000);
  assert.ok(!by['2100'] && !by['2110'] && !by['2120']);
  assert.equal((await trialBalance(f.env.DB)).net, 0);
});

test('accrual uses the captured rate after the rate card changes', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  const id = await timesheet(f, projectId, { rate_paise: 6000 });
  f.sqlite.exec("INSERT INTO service_rate_cards (company_id, product_id, rate_paise, rate_unit, effective_from, is_active) VALUES ('default', 'consult', 9000, 'per_hour', '2026-05-01', 1)");
  const response = await accrual(f, projectId, 'accrual-frozen', [id]);
  const text = await response.text();
  assert.equal(response.status, 201, text);
  const stored = f.sqlite.prepare("SELECT earned_paise FROM service_revenue_accrual_timesheets WHERE accrual_ref='accrual-frozen'").get();
  assert.equal(stored.earned_paise, 6000);
});

test('milestone invoice with no earned asset defers taxable value and posts GST only', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  const response = await milestone(f, projectId, 'invoice-no-asset');
  const text = await response.text();
  assert.equal(response.status, 201, text);
  const out = JSON.parse(text);
  assert.equal(out.contract_asset_applied_paise, 0);
  assert.equal(out.deferred_revenue_paise, 100000);
  const by = accounts(voucher(f, 'service_milestone_invoice', 'invoice-no-asset'));
  assert.equal(by['1100'].debit_paise, 118000);
  assert.equal(by['2020'].credit_paise, 100000);
  assert.equal(by['2100'].credit_paise, 9000);
  assert.equal(by['2110'].credit_paise, 9000);
  assert.ok(!by['4100'] && !by['1110']);
  assert.equal((await trialBalance(f.env.DB)).net, 0);

  const retry = await milestone(f, projectId, 'invoice-no-asset');
  const retryText = await retry.text();
  assert.equal(retry.status, 200, retryText);
  assert.equal(JSON.parse(retryText).duplicate, true);
  const changed = await milestone(f, projectId, 'invoice-no-asset', {
    lines: [{ product_id: 'consult', qty: 1, rate_paise: 90000 }],
  });
  assert.equal(changed.status, 409, await changed.text());
  const repeatedMilestone = await milestone(f, projectId, 'invoice-no-asset-2');
  assert.equal(repeatedMilestone.status, 409, await repeatedMilestone.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type='service_milestone_invoice'").get().n, 1);
});

test('composition registration posts a bill of supply with no GST', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  const settings = await f.call('/settings', {
    method: 'PUT', body: { gst_registration: 'composition' },
  });
  assert.equal(settings.status, 200, await settings.text());
  const response = await milestone(f, projectId, 'invoice-composition');
  assert.equal(response.status, 201, await response.text());
  const by = accounts(voucher(f, 'service_milestone_invoice', 'invoice-composition'));
  assert.equal(by['1100'].debit_paise, 100000);
  assert.equal(by['2020'].credit_paise, 100000);
  assert.ok(!by['2100'] && !by['2110'] && !by['2120']);
});

test('milestone invoices use the GST rate effective on the invoice date', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  f.sqlite.exec("UPDATE service_gst_rate_history SET effective_to = '2026-05-31' WHERE product_id = 'consult'");
  f.sqlite.exec("INSERT INTO service_gst_rate_history (company_id, product_id, gst_rate_bps, effective_from) VALUES ('default', 'consult', 1200, '2026-06-01')");
  const projectId = await project(f);
  const response = await milestone(f, projectId, 'invoice-rate-change', { invoice_date: '2026-06-01' });
  assert.equal(response.status, 201, await response.text());
  const by = accounts(voucher(f, 'service_milestone_invoice', 'invoice-rate-change'));
  assert.equal(by['2100'].credit_paise, 6000);
  assert.equal(by['2110'].credit_paise, 6000);
  assert.equal(by['2020'].credit_paise, 100000);
});

test('milestone invoice consumes earned asset first and defers only the excess', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  const id = await timesheet(f, projectId, { rate_paise: 6000 });
  assert.equal((await accrual(f, projectId, 'accrual-partial', [id])).status, 201);
  const response = await milestone(f, projectId, 'invoice-partial');
  const text = await response.text();
  assert.equal(response.status, 201, text);
  const out = JSON.parse(text);
  assert.equal(out.contract_asset_applied_paise, 6000);
  assert.equal(out.deferred_revenue_paise, 94000);
  const by = accounts(voucher(f, 'service_milestone_invoice', 'invoice-partial'));
  assert.equal(by['1110'].credit_paise, 6000);
  assert.equal(by['2020'].credit_paise, 94000);
  assert.ok(!by['4100']);
  assert.equal((await trialBalance(f.env.DB)).net, 0);
});

test('invoice-first accrual releases Deferred Revenue before creating an asset', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  assert.equal((await milestone(f, projectId, 'invoice-first', { invoice_date: '2026-05-01' })).status, 201);
  const id = await timesheet(f, projectId, { rate_paise: 6000 });
  const response = await accrual(f, projectId, 'accrual-after-invoice', [id]);
  const text = await response.text();
  assert.equal(response.status, 201, text);
  const out = JSON.parse(text);
  assert.equal(out.deferred_released_paise, 6000);
  assert.equal(out.contract_asset_created_paise, 0);
  const by = accounts(voucher(f, 'service_revenue_accrual', 'accrual-after-invoice'));
  assert.equal(by['2020'].debit_paise, 6000);
  assert.equal(by['4100'].credit_paise, 6000);
  assert.ok(!by['1110']);
  assert.equal((await trialBalance(f.env.DB)).net, 0);
});

test('a backdated milestone invoice cannot bypass an existing later accrual', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  const id = await timesheet(f, projectId, { work_date: '2026-06-15' });
  const accrued = await accrual(f, projectId, 'future-accrual', [id], { period_end: '2026-06-30' });
  assert.equal(accrued.status, 201, await accrued.text());
  const response = await milestone(f, projectId, 'backdated-invoice', { invoice_date: '2026-06-01' });
  assert.equal(response.status, 409, await response.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type='service_milestone_invoice'").get().n, 0);
});

test('a timesheet already consumed by WIP cannot enter hourly revenue accrual', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  const id = await timesheet(f, projectId);
  f.sqlite.prepare('UPDATE timesheets SET billed = 1 WHERE id = ?').run(id);
  const response = await accrual(f, projectId, 'already-billed', [id]);
  assert.equal(response.status, 409, await response.text());
});

test('a project engagement binding cannot change after Step 5 evidence exists', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  const id = await timesheet(f, projectId);
  assert.equal((await accrual(f, projectId, 'binding-lock', [id])).status, 201);
  const response = await f.call(`/projects/${projectId}`, {
    method: 'PATCH', body: { engagement_type_code: 'DEV_NO_RIGHT_TO_PAY' },
  });
  assert.equal(response.status, 409, await response.text());
});

test('the same timesheet cannot be accrued twice and retry is idempotent', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  const id = await timesheet(f, projectId);
  const first = await accrual(f, projectId, 'accrual-retry', [id]);
  assert.equal(first.status, 201, await first.text());
  const retry = await accrual(f, projectId, 'accrual-retry', [id]);
  const retryText = await retry.text();
  assert.equal(retry.status, 200, retryText);
  assert.equal(JSON.parse(retryText).duplicate, true);
  const other = await accrual(f, projectId, 'accrual-other', [id]);
  assert.equal(other.status, 409, await other.text());
  const changed = await accrual(f, projectId, 'accrual-retry', [id], { narration: 'changed request' });
  assert.equal(changed.status, 409, await changed.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type='service_revenue_accrual'").get().n, 1);
});

test('Step 5 requires approval, project binding, and admin credentials', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const unapprovedProject = await project(f);
  const id = await timesheet(f, unapprovedProject);
  assert.equal((await accrual(f, unapprovedProject, 'unapproved', [id])).status, 409);
  const till = await f.call('/service-revenue/accrual', {
    token: TOKEN, method: 'POST', body: { client_ref: 'x' },
  });
  assert.ok(till.status === 401 || till.status === 403);
});

test('Step 5 refuses advance adjustment instead of touching the advance liability', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approveHourly(f);
  const projectId = await project(f);
  const response = await milestone(f, projectId, 'invoice-advance', { advance_ref: 'advance-1' });
  assert.equal(response.status, 409, await response.text());
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, 0);
});
