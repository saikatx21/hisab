/** Phase 3 Step 4: TDS-adjusted receipts and reviewed 26AS matches. */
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
  '0024_companies.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0057_cheque_accounts.sql', '0058_cheque_instruments.sql', '0063_service_receipt_cheque_mode.sql',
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
  const env = { DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN, ENVIRONMENT: 'test' };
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

const approve = f => f.call('/service-engagement-types/DEV_NO_RIGHT_TO_PAY/approve', {
  method: 'POST', body: { approved_by_management: 'MD', approved_by_ca: 'CA Firm LLP' },
});

async function createInvoice(f, overrides = {}) {
  const response = await f.call('/service-invoices', {
    method: 'POST',
    body: {
      client_ref: 'si-1', engagement_type_code: 'DEV_NO_RIGHT_TO_PAY',
      place_of_supply: '19',
      lines: [{ product_id: 'consult', qty: 1, rate_paise: 100000, tds_section_code: '194J_b' }],
      invoice_date: '2026-05-15', ...overrides,
    },
  });
  assert.equal(response.status, 201, await response.text());
  return response;
}

const tdsReceipt = (f, overrides = {}) => f.call('/service-receipts', {
  method: 'POST',
  body: {
    client_ref: 'tds-rv-1', is_advance: false, invoice_ref: 'si-1',
    receipt_date: '2026-06-15', receipt_mode: 'bank',
    received_paise: 108000, gross_settled_paise: 118000, tds_deducted_paise: 10000,
    deductor_ref: 'customer-1',
    tds_allocations: [{
      invoice_line_id: 1, tds_section_code: '194J_b', payee_type: 'any',
      tds_base_paise: 100000, tds_deducted_paise: 10000,
      gross_allocated_paise: 118000, deduction_basis: 'GST_EXCLUSIVE',
    }],
    ...overrides,
  },
});

test('TDS receipt is refused before framework confirmation and writes nothing', async t => {
  const f = fixture(t);
  await approve(f);
  await createInvoice(f).catch(() => {});
  // The invoice itself cannot post without framework confirmation; the receipt
  // must fail at its own gate before attempting any document or voucher write.
  const response = await tdsReceipt(f);
  assert.equal(response.status, 409, await response.text());
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM service_receipts').get().n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, 0);
});

test('full TDS receipt posts Bank, TDS Receivable and Debtors exactly', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  await approve(f);
  await createInvoice(f);
  const response = await tdsReceipt(f);
  const text = await response.text();
  assert.equal(response.status, 201, text);
  const out = JSON.parse(text);
  assert.equal(out.received_paise, 108000);
  assert.equal(out.gross_settled_paise, 118000);
  assert.equal(out.tds_deducted_paise, 10000);
  assert.equal(out.tds_event_date, '2026-05-15', 'earlier invoice date is snapshotted');

  const voucher = f.sqlite.prepare("SELECT id FROM vouchers WHERE type = 'service_receipt' AND ref = 'tds-rv-1'").get();
  const lines = f.sqlite.prepare(
    'SELECT account_code, debit_paise, credit_paise FROM voucher_lines WHERE voucher_id = ?'
  ).all(voucher.id);
  const by = Object.fromEntries(lines.map(line => [line.account_code, line]));
  assert.equal(by['1010'].debit_paise, 108000);
  assert.equal(by['1330'].debit_paise, 10000);
  assert.equal(by['1100'].credit_paise, 118000);
  assert.ok(!by['4100'] && !by['2100'] && !by['2110'] && !by['2120']);

  const allocation = f.sqlite.prepare(
    'SELECT payment_code, tds_rate_bps, tds_event_date, reconciliation_status FROM tds_receipt_allocations'
  ).get();
  assert.equal(allocation.payment_code, '1027');
  assert.equal(allocation.tds_rate_bps, 1000);
  assert.equal(allocation.tds_event_date, '2026-05-15');
  assert.equal(allocation.reconciliation_status, 'PENDING');
  assert.equal((await trialBalance(f.env.DB)).net, 0);
});

test('TDS Receivable report returns saved allocation data by event date and company', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  await approve(f);
  await createInvoice(f);
  const receipt = await tdsReceipt(f);
  assert.equal(receipt.status, 201, await receipt.text());

  const response = await f.call('/reports/tds-receivable?from=2026-05-01&to=2026-05-31');
  const responseText = await response.text();
  assert.equal(response.status, 200, responseText);
  const report = JSON.parse(responseText);
  assert.equal(report.allocations.length, 1);
  assert.deepEqual(
    {
      receipt_ref: report.allocations[0].receipt_ref,
      invoice_ref: report.allocations[0].invoice_ref,
      section_code: report.allocations[0].tds_section_code,
      event_date: report.allocations[0].tds_event_date,
      base_paise: report.allocations[0].tds_base_paise,
      deducted_paise: report.allocations[0].tds_deducted_paise,
      matched_paise: report.allocations[0].matched_paise,
      status: report.allocations[0].reconciliation_status,
    },
    {
      receipt_ref: 'tds-rv-1', invoice_ref: 'si-1', section_code: '194J_b',
      event_date: '2026-05-15', base_paise: 100000, deducted_paise: 10000,
      matched_paise: 0, status: 'PENDING',
    },
  );

  const outsidePeriod = await f.call('/reports/tds-receivable?from=2026-06-01&to=2026-06-30');
  assert.deepEqual((await outsidePeriod.json()).allocations, []);

  f.env.COMPANY_ID = 'another-company';
  const otherCompany = await f.call('/reports/tds-receivable?from=2026-05-01&to=2026-05-31');
  assert.deepEqual((await otherCompany.json()).allocations, []);

  const invalidLimit = await f.call('/reports/tds-receivable?limit=501');
  assert.equal(invalidLimit.status, 400);
  const till = await f.call('/reports/tds-receivable', { token: TOKEN });
  assert.equal(till.status, 401);
});

test('TDS cheque receipt posts Cheques in Hand for cash received and records the instrument', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f); await createInvoice(f);
  const response = await tdsReceipt(f, {
    receipt_mode: 'cheque',
    cheque: { instrument_number: '123987', instrument_date: '2026-06-15', bank_name: 'TDS Bank' },
  });
  assert.equal(response.status, 201, await response.text());
  const voucher = f.sqlite.prepare("SELECT id FROM vouchers WHERE type = 'service_receipt' AND ref = 'tds-rv-1'").get();
  const lines = f.sqlite.prepare('SELECT account_code, debit_paise FROM voucher_lines WHERE voucher_id = ?').all(voucher.id);
  const by = Object.fromEntries(lines.map(line => [line.account_code, line.debit_paise]));
  assert.equal(by['1020'], 108000);
  assert.equal(by['1330'], 10000);
  const instrument = f.sqlite.prepare("SELECT direction, amount_paise, instrument_last4 FROM cheque_instruments WHERE source_ref = 'tds-rv-1'").get();
  assert.deepEqual({ ...instrument }, { direction: 'received', amount_paise: 108000, instrument_last4: '3987' });
  assert.equal((await trialBalance(f.env.DB)).net, 0);
});

test('actual TDS is recorded without recomputing the configured rate', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f); await createInvoice(f);
  const response = await tdsReceipt(f, {
    received_paise: 117000, gross_settled_paise: 118000, tds_deducted_paise: 1000,
    tds_allocations: [{
      invoice_line_id: 1, tds_section_code: '194J_b', tds_base_paise: 100000,
      tds_deducted_paise: 1000, gross_allocated_paise: 118000,
    }],
  });
  assert.equal(response.status, 201, await response.text());
  assert.equal(f.sqlite.prepare('SELECT tds_deducted_paise FROM service_receipts').get().tds_deducted_paise, 1000);
});

test('malformed allocation objects return a controlled 400', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f); await createInvoice(f);
  const response = await tdsReceipt(f, { tds_allocations: [null] });
  assert.equal(response.status, 400, await response.text());
});

test('zero-TDS settlement needs no allocation and cannot over-settle', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f); await createInvoice(f);
  const first = await tdsReceipt(f, {
    client_ref: 'zero-tds', received_paise: 118000, gross_settled_paise: 118000,
    tds_deducted_paise: 0, deductor_ref: null, tds_allocations: [],
  });
  assert.equal(first.status, 201, await first.text());
  const second = await tdsReceipt(f, {
    client_ref: 'over-settle', received_paise: 1, gross_settled_paise: 1,
    tds_deducted_paise: 0, deductor_ref: null, tds_allocations: [],
  });
  assert.equal(second.status, 409, await second.text());
});

test('TDS receipt retries are idempotent and changed bodies conflict', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f); await createInvoice(f);
  assert.equal((await tdsReceipt(f)).status, 201);
  const retry = await tdsReceipt(f);
  const retryText = await retry.text();
  assert.equal(retry.status, 200, retryText);
  assert.equal(JSON.parse(retryText).duplicate, true);
  const changed = await tdsReceipt(f, {
    received_paise: 107000, gross_settled_paise: 117000,
    tds_allocations: [{
      invoice_line_id: 1, tds_section_code: '194J_b', payee_type: 'any',
      tds_base_paise: 100000, tds_deducted_paise: 10000,
      gross_allocated_paise: 117000, deduction_basis: 'GST_EXCLUSIVE',
    }],
  });
  assert.equal(changed.status, 409, await changed.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type='service_receipt'").get().n, 1);
});

test('26AS reconciliation records a match without changing the original voucher', async t => {
  const f = fixture(t);
  await confirmFramework(f); await approve(f); await createInvoice(f); await tdsReceipt(f);
  const allocation = f.sqlite.prepare('SELECT id FROM tds_receipt_allocations').get();
  const before = f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type='service_receipt'").get().n;
  const response = await f.call('/service-receipts/tds-rv-1/26as-reconcile', {
    method: 'POST',
    body: {
      reconciliation_ref: '26as-1', matches: [{ allocation_id: allocation.id, matched_paise: 10000 }],
      financial_year: '26-27', quarter: 'Q1', deductor_tan: 'ABCD12345E',
      statement_ref: '26AS-LINE-1', statement_date: '2026-08-15',
    },
  });
  const text = await response.text();
  assert.equal(response.status, 201, text);
  assert.equal(JSON.parse(text).status, 'MATCHED');
  assert.equal(f.sqlite.prepare('SELECT tds_reconciliation_status FROM service_receipts').get().tds_reconciliation_status, 'MATCHED');
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type='service_receipt'").get().n, before);
  const retry = await f.call('/service-receipts/tds-rv-1/26as-reconcile', {
    method: 'POST',
    body: {
      reconciliation_ref: '26as-1', matches: [{ allocation_id: allocation.id, matched_paise: 10000 }],
      financial_year: '26-27', quarter: 'Q1', deductor_tan: 'ABCD12345E',
      statement_ref: '26AS-LINE-1', statement_date: '2026-08-15',
    },
  });
  const retryText = await retry.text();
  assert.equal(retry.status, 200, retryText);
  assert.equal(JSON.parse(retryText).duplicate, true);
});

test('till credentials cannot reconcile a TDS receipt', async t => {
  const f = fixture(t);
  const response = await f.call('/service-receipts/nope/26as-reconcile', {
    token: TOKEN,
    method: 'POST',
    body: { reconciliation_ref: 'x', matches: [{ allocation_id: 1, matched_paise: 1 }] },
  });
  assert.ok(response.status === 401 || response.status === 403, `got ${response.status}`);
});
