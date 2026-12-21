/** Phase 3 Step 2: point-in-time WIP at cost, against the full chain. */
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
  '0098_company_scoped_voucher_ref.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, companyId = 'default') {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  sqlite.exec(
    "INSERT INTO products (id, name, price, stock, category, kind, tax_code, gst_rate_bps, unit) " +
    "VALUES ('consult', 'Consulting', 0, 0, 'services', 'service', '998311', 1800, 'NA')"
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
      } catch (error) { sqlite.exec('ROLLBACK'); throw error; }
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

const approve = (f, code = 'DEV_NO_RIGHT_TO_PAY') => f.call(`/service-engagement-types/${code}/approve`, {
  method: 'POST', body: { approved_by_management: 'MD', approved_by_ca: 'CA Firm LLP' },
});

async function project(f) {
  const response = await f.call('/projects', {
    method: 'POST', body: { code: 'WIP-1', name: 'Point in time delivery', start_date: '2026-04-01' },
  });
  assert.equal(response.status, 201, await response.text());
  return f.sqlite.prepare("SELECT id FROM projects WHERE code = 'WIP-1'").get().id;
}

async function timesheet(f, projectId, extra = {}) {
  const response = await f.call('/timesheets', {
    method: 'POST',
    body: { project_id: projectId, work_date: '2026-05-01', minutes: 60, billable: true, ...extra },
  });
  assert.equal(response.status, 201, await response.text());
  return f.sqlite.prepare('SELECT MAX(id) AS id FROM timesheets').get().id;
}

async function invoice(f) {
  const response = await f.call('/service-invoices', {
    method: 'POST',
    body: {
      client_ref: 'wip-invoice-1', engagement_type_code: 'DEV_NO_RIGHT_TO_PAY',
      place_of_supply: '19', invoice_date: '2026-06-01',
      lines: [{ product_id: 'consult', qty: 1, rate_paise: 100000 }],
    },
  });
  assert.equal(response.status, 201, await response.text());
}

function accrual(f, projectId, ids, overrides = {}) {
  return f.call('/service-wip/accrual', {
    method: 'POST',
    body: {
      client_ref: 'wip-1', project_id: projectId,
      engagement_type_code: 'DEV_NO_RIGHT_TO_PAY', period_end: '2026-05-31',
      timesheet_ids: ids, costing_rate_paise: 6000,
      costing_basis: 'CTC hourly rate per approved cost sheet',
      overhead_paise: 500, overhead_basis: 'Approved attributable overhead allocation',
      ...overrides,
    },
  });
}

test('point-in-time WIP accrual posts explicit labour cost plus overhead', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f);
  const projectId = await project(f);
  const first = await timesheet(f, projectId, { minutes: 60 });
  const second = await timesheet(f, projectId, { minutes: 30 });
  const response = await accrual(f, projectId, [first, second]);
  const text = await response.text();
  assert.equal(response.status, 201, text);
  const out = JSON.parse(text);
  assert.equal(out.minutes, 90);
  assert.equal(out.direct_cost_paise, 9000);
  assert.equal(out.overhead_paise, 500);
  assert.equal(out.total_paise, 9500);
  const voucher = f.sqlite.prepare("SELECT id FROM vouchers WHERE type='service_wip_accrual' AND ref='wip-1'").get();
  const lines = f.sqlite.prepare('SELECT account_code, debit_paise, credit_paise FROM voucher_lines WHERE voucher_id = ?').all(voucher.id);
  const by = Object.fromEntries(lines.map(line => [line.account_code, line]));
  assert.equal(by['1210'].debit_paise, 9500);
  assert.equal(by['5110'].credit_paise, 9500);
  assert.equal((await trialBalance(f.env.DB)).net, 0);
});

test('WIP refuses over-time engagements and unapproved types', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const projectId = await project(f);
  const id = await timesheet(f, projectId);
  const proposed = await accrual(f, projectId, [id]);
  assert.equal(proposed.status, 409, await proposed.text());
  await approve(f, 'TM_HOURLY');
  const overTime = await accrual(f, projectId, [id], {
    client_ref: 'wip-2', engagement_type_code: 'TM_HOURLY',
  });
  assert.equal(overTime.status, 409, await overTime.text());
});

test('WIP requires a documented basis for positive overhead', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f);
  const projectId = await project(f); const id = await timesheet(f, projectId);
  const response = await accrual(f, projectId, [id], { overhead_basis: '' });
  assert.equal(response.status, 400, await response.text());
});

test('WIP rejects non-billable and already allocated timesheets', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f);
  const projectId = await project(f);
  const nonBillable = await timesheet(f, projectId, { billable: false });
  const rejected = await accrual(f, projectId, [nonBillable]);
  assert.equal(rejected.status, 409, await rejected.text());
  const billable = await timesheet(f, projectId);
  assert.equal((await accrual(f, projectId, [billable])).status, 201);
  const duplicate = await accrual(f, projectId, [billable], { client_ref: 'wip-2' });
  assert.equal(duplicate.status, 409, await duplicate.text());
});

test('WIP accrual retries idempotently and changed payload conflicts', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f);
  const projectId = await project(f); const id = await timesheet(f, projectId);
  assert.equal((await accrual(f, projectId, [id])).status, 201);
  const retry = await accrual(f, projectId, [id]);
  const retryText = await retry.text();
  assert.equal(retry.status, 200, retryText);
  assert.equal(JSON.parse(retryText).duplicate, true);
  const changed = await accrual(f, projectId, [id], { costing_rate_paise: 7000 });
  assert.equal(changed.status, 409, await changed.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type='service_wip_accrual'").get().n, 1);
});

test('WIP release reverses exact cost against a posted service invoice', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f);
  const projectId = await project(f); const id = await timesheet(f, projectId);
  assert.equal((await accrual(f, projectId, [id])).status, 201);
  await invoice(f);
  const response = await f.call('/service-wip/wip-1/release', {
    method: 'POST', body: { release_ref: 'wip-release-1', invoice_ref: 'wip-invoice-1', release_date: '2026-06-01' },
  });
  const text = await response.text();
  assert.equal(response.status, 201, text);
  const release = f.sqlite.prepare("SELECT id FROM vouchers WHERE type='service_wip_release' AND ref='wip-release-1'").get();
  const lines = f.sqlite.prepare('SELECT account_code, debit_paise, credit_paise FROM voucher_lines WHERE voucher_id = ?').all(release.id);
  const by = Object.fromEntries(lines.map(line => [line.account_code, line]));
  assert.equal(by['5110'].debit_paise, 6500);
  assert.equal(by['1210'].credit_paise, 6500);
  assert.equal(f.sqlite.prepare("SELECT status FROM service_wip_entries WHERE client_ref='wip-1'").get().status, 'RELEASED');
  assert.equal(f.sqlite.prepare('SELECT billed FROM timesheets WHERE id = ?').get(id).billed, 1);
  assert.equal((await trialBalance(f.env.DB)).net, 0);
});

test('service invoice posts when another company already has the same voucher reference', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f);

  f.sqlite.prepare(
    "INSERT INTO vouchers (company_id, type, ref, narration) VALUES (?, 'service_invoice', ?, ?)"
  ).run('other-company', 'shared-service-ref', 'Other company service invoice');
  const otherVoucherId = f.sqlite.prepare(
    "SELECT id FROM vouchers WHERE company_id = 'other-company' AND type = 'service_invoice' AND ref = ?"
  ).get('shared-service-ref').id;
  f.sqlite.prepare(
    "INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, '1000', 1, 0), (?, '4000', 0, 1)"
  ).run(otherVoucherId, otherVoucherId);

  const response = await f.call('/service-invoices', {
    method: 'POST',
    body: {
      client_ref: 'shared-service-ref', engagement_type_code: 'DEV_NO_RIGHT_TO_PAY',
      place_of_supply: '19', invoice_date: '2026-06-01',
      lines: [{ product_id: 'consult', qty: 1, rate_paise: 100000 }],
    },
  });
  const text = await response.text();
  assert.equal(response.status, 201, text);
  const createdInvoice = f.sqlite.prepare(
    'SELECT company_id, invoice_no, total_paise FROM service_invoices WHERE client_ref = ?'
  ).get('shared-service-ref');
  assert.equal(createdInvoice.company_id, 'default');
  assert.ok(createdInvoice.invoice_no);
  assert.equal(createdInvoice.total_paise, JSON.parse(text).total_paise);

  const vouchers = f.sqlite.prepare(
    "SELECT id, company_id FROM vouchers WHERE type = 'service_invoice' AND ref = ? ORDER BY company_id"
  ).all('shared-service-ref');
  assert.deepEqual(vouchers.map(row => row.company_id), ['default', 'other-company']);
  const postedVoucherId = vouchers.find(row => row.company_id === 'default').id;
  const postedLines = f.sqlite.prepare(
    'SELECT account_code, debit_paise, credit_paise FROM voucher_lines WHERE voucher_id = ?'
  ).all(postedVoucherId);
  assert.ok(postedLines.some(line => line.account_code === '1100' && line.debit_paise > 0));
  assert.ok(postedLines.some(line => line.account_code === '4100' && line.credit_paise === 100000));
  assert.equal(f.sqlite.prepare(
    'SELECT COUNT(*) AS n FROM voucher_lines WHERE voucher_id = ?'
  ).get(otherVoucherId).n, 2);
  assert.equal((await trialBalance(f.env.DB)).net, 0);
});

test('till credentials cannot create or release WIP', async t => {
  const f = fixture(t);
  const accrualResponse = await f.call('/service-wip/accrual', {
    token: TOKEN, method: 'POST', body: { client_ref: 'x' },
  });
  assert.ok(accrualResponse.status === 401 || accrualResponse.status === 403);
  const releaseResponse = await f.call('/service-wip/x/release', {
    token: TOKEN, method: 'POST', body: { release_ref: 'x', invoice_ref: 'x' },
  });
  assert.ok(releaseResponse.status === 401 || releaseResponse.status === 403);
});
