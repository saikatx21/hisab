/**
 * Point-in-time service invoice posting (Step 1), against the full chain.
 *
 * Proves the hard gate (CA determinations 1 and 5): no service revenue posts
 * unless the entity framework is confirmed AND the engagement type is APPROVED
 * by both management and the CA. Once gated open, the entry is exactly
 * Dr Sundry Debtors / Cr Service Income / Cr Output GST / +/- Round Off,
 * per line GST, idempotent on client_ref, and the trial balance nets to zero.
 */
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
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, companyId = 'default') {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  // A point-in-time service item.
  sqlite.exec(
    "INSERT INTO products (id, name, price, stock, category, kind, tax_code, gst_rate_bps, unit) " +
    "VALUES ('consult', 'Consulting', 0, 0, 'services', 'service', '998311', 1800, 'NA')"
  );
  // Seller state = 19 (from 0002 default). Keep it so place-of-supply logic is testable.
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

const confirmFramework = f =>
  f.call('/settings', { method: 'PUT', body: { accounting_framework: 'as', accounting_framework_confirmed: '1' } });

const approve = (f, code = 'DEV_NO_RIGHT_TO_PAY') =>
  f.call(`/service-engagement-types/${code}/approve`, {
    method: 'POST', body: { approved_by_management: 'MD', approved_by_ca: 'CA Firm LLP' },
  });

const invoice = (f, overrides = {}) => f.call('/service-invoices', {
  method: 'POST',
  body: {
    client_ref: 'si-1', engagement_type_code: 'DEV_NO_RIGHT_TO_PAY',
    place_of_supply: '19',
    lines: [{ product_id: 'consult', qty: 1, rate_paise: 100000 }],
    invoice_date: '2026-05-15', ...overrides,
  },
});

// --- the gate --------------------------------------------------------------

test('posting is refused until the accounting framework is confirmed', async t => {
  const f = fixture(t);
  await approve(f);                      // engagement approved, but framework not confirmed
  const r = await invoice(f);
  const bodyText = await r.text();
  assert.equal(r.status, 409, bodyText);
  assert.match(JSON.parse(bodyText).error, /framework/i);
});

test('posting is refused until the engagement type is APPROVED', async t => {
  const f = fixture(t);
  await confirmFramework(f);             // framework confirmed, but engagement still PROPOSED
  const r = await invoice(f);
  const bodyText = await r.text();
  assert.equal(r.status, 409, bodyText);
  assert.match(JSON.parse(bodyText).error, /APPROVED/);
});

test('approval requires both management and CA signatures', async t => {
  const f = fixture(t);
  const bad = await f.call('/service-engagement-types/DEV_NO_RIGHT_TO_PAY/approve', {
    method: 'POST', body: { approved_by_management: 'MD' },
  });
  assert.equal(bad.status, 400, await bad.text());
});

test('a non-POINT_IN_TIME engagement cannot be invoiced in this step', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  await approve(f, 'TM_HOURLY');          // over-time engagement
  const r = await invoice(f, { engagement_type_code: 'TM_HOURLY' });
  const bodyText = await r.text();
  assert.equal(r.status, 409, bodyText);
  assert.match(JSON.parse(bodyText).error, /POINT_IN_TIME/);
});

// --- the happy path --------------------------------------------------------

test('an approved, confirmed point-in-time invoice posts the correct entry', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  await approve(f);
  const r = await invoice(f);
  const bodyText = await r.text();
  assert.equal(r.status, 201, bodyText);
  const out = JSON.parse(bodyText);
  assert.equal(out.taxable_paise, 100000);

  // Per-document journal assertion: Dr Debtors 118000; Cr Service Income 100000;
  // Cr Output CGST 9000 + SGST 9000 (intra-state, seller 19 = buyer 19).
  const vid = f.sqlite.prepare("SELECT id FROM vouchers WHERE type='service_invoice' AND ref='si-1'").get().id;
  const lines = f.sqlite.prepare(
    'SELECT account_code, debit_paise, credit_paise FROM voucher_lines WHERE voucher_id = ? ORDER BY account_code'
  ).all(vid);
  const byAcc = Object.fromEntries(lines.map(l => [l.account_code, l]));
  assert.equal(byAcc['1100'].debit_paise, 118000, 'Dr Sundry Debtors gross');
  assert.equal(byAcc['4100'].credit_paise, 100000, 'Cr Service Income taxable');
  assert.equal(byAcc['2100'].credit_paise, 9000, 'Cr Output CGST');
  assert.equal(byAcc['2110'].credit_paise, 9000, 'Cr Output SGST');
  assert.ok(!byAcc['2120'], 'no IGST on an intra-state invoice');

  // The voucher balances and the whole trial balance nets to zero.
  const totalDr = lines.reduce((s, l) => s + l.debit_paise, 0);
  const totalCr = lines.reduce((s, l) => s + l.credit_paise, 0);
  assert.equal(totalDr, totalCr, 'voucher balances');
  const tb = await trialBalance(f.env.DB);
  assert.equal(tb.net, 0, 'trial balance nets to zero');
});

test('inter-state invoice posts IGST, not CGST/SGST', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  await approve(f);
  const r = await invoice(f, { place_of_supply: '27' });   // Maharashtra vs seller WB(19)
  assert.equal(r.status, 201, await r.text());
  const vid = f.sqlite.prepare("SELECT id FROM vouchers WHERE type='service_invoice' AND ref='si-1'").get().id;
  const lines = f.sqlite.prepare('SELECT account_code, credit_paise FROM voucher_lines WHERE voucher_id = ?').all(vid);
  const byAcc = Object.fromEntries(lines.map(l => [l.account_code, l.credit_paise]));
  assert.equal(byAcc['2120'], 18000, 'Cr Output IGST 18%');
  assert.ok(!('2100' in byAcc) && !('2110' in byAcc), 'no CGST/SGST inter-state');
});

test('a retried client_ref posts once (idempotent)', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  await approve(f);
  const first = await invoice(f);
  assert.equal(first.status, 201);
  const retry = await invoice(f);
  const retryText = await retry.text();
  assert.equal(retry.status, 200, retryText);
  assert.equal(JSON.parse(retryText).duplicate, true);
  const count = f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type='service_invoice'").get().n;
  assert.equal(count, 1, 'only one voucher posted for the repeated key');
});

test('the till token cannot approve an engagement type', async t => {
  const f = fixture(t);
  const r = await f.call('/service-engagement-types/DEV_NO_RIGHT_TO_PAY/approve', {
    token: TOKEN, method: 'POST', body: { approved_by_management: 'x', approved_by_ca: 'y' },
  });
  assert.ok(r.status === 401 || r.status === 403, `till approve denied, got ${r.status}`);
});
