/**
 * Service advance receipt posting (Step 3, CA answer Q3), against the full chain.
 *
 * GST is payable on receipt; the advance is a liability (Advance from Customer),
 * NOT revenue — Service Income must not move. Entry:
 *   Dr Cash/Bank / Cr Advance from Customer / Cr Output GST.
 * Gated on a confirmed accounting framework. Tax-inclusive by default; GST split
 * by place of supply; idempotent on client_ref; trial balance nets to zero.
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
  '0014_service_receipts.sql',
  '0015_tds_receipts_26as.sql',
  '0024_companies.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0057_cheque_accounts.sql', '0058_cheque_instruments.sql', '0063_service_receipt_cheque_mode.sql',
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
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN, ENVIRONMENT: 'test' };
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

const receipt = (f, overrides = {}) => f.call('/service-receipts', {
  method: 'POST',
  body: {
    client_ref: 'rv-1', received_paise: 118000, gst_rate_bps: 1800,
    receipt_mode: 'bank', place_of_supply: '19', receipt_date: '2026-05-15',
    ...overrides,
  },
});

test('a receipt is refused until the accounting framework is confirmed', async t => {
  const f = fixture(t);
  const r = await receipt(f);
  const txt = await r.text();
  assert.equal(r.status, 409, txt);
  assert.match(JSON.parse(txt).error, /framework/i);
});

test('a confirmed tax-inclusive intra-state advance posts GST on receipt, no revenue', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const r = await receipt(f);
  const txt = await r.text();
  assert.equal(r.status, 201, txt);
  const out = JSON.parse(txt);
  assert.equal(out.taxable_paise, 100000);
  assert.equal(out.tax_paise, 18000);
  assert.equal(out.received_paise, 118000);

  const vid = f.sqlite.prepare("SELECT id FROM vouchers WHERE type='service_receipt' AND ref='rv-1'").get().id;
  const lines = f.sqlite.prepare('SELECT account_code, debit_paise, credit_paise FROM voucher_lines WHERE voucher_id = ?').all(vid);
  const by = Object.fromEntries(lines.map(l => [l.account_code, l]));
  assert.equal(by['1010'].debit_paise, 118000, 'Dr Bank received');
  assert.equal(by['2010'].credit_paise, 100000, 'Cr Advance from Customer taxable');
  assert.equal(by['2100'].credit_paise, 9000, 'Cr Output CGST');
  assert.equal(by['2110'].credit_paise, 9000, 'Cr Output SGST');
  assert.ok(!by['4100'], 'Service Income must NOT move on an advance');

  const tb = await trialBalance(f.env.DB);
  assert.equal(tb.net, 0, 'trial balance nets to zero');
});

test('tax-inclusive split always re-sums to the amount received', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const r = await receipt(f, { received_paise: 100000 });  // odd gross
  const out = JSON.parse(await r.text());
  assert.equal(out.taxable_paise + out.tax_paise, out.received_paise, 'no paise lost');
});

test('an inter-state advance posts IGST', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const r = await receipt(f, { place_of_supply: '27' });
  assert.equal(r.status, 201, await r.text());
  const vid = f.sqlite.prepare("SELECT id FROM vouchers WHERE type='service_receipt' AND ref='rv-1'").get().id;
  const by = Object.fromEntries(
    f.sqlite.prepare('SELECT account_code, credit_paise FROM voucher_lines WHERE voucher_id = ?').all(vid)
      .map(l => [l.account_code, l.credit_paise])
  );
  assert.equal(by['2120'], 18000, 'Cr Output IGST');
  assert.ok(!('2100' in by) && !('2110' in by));
});

test('a cash advance lands in Cash in Hand', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const r = await receipt(f, { receipt_mode: 'cash' });
  assert.equal(r.status, 201, await r.text());
  const vid = f.sqlite.prepare("SELECT id FROM vouchers WHERE type='service_receipt' AND ref='rv-1'").get().id;
  const by = Object.fromEntries(
    f.sqlite.prepare('SELECT account_code, debit_paise FROM voucher_lines WHERE voucher_id = ?').all(vid)
      .map(l => [l.account_code, l.debit_paise])
  );
  assert.equal(by['1000'], 118000, 'Dr Cash in Hand');
});

test('a cheque advance is listed as received and posts to Cheques in Hand', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const r = await receipt(f, {
    receipt_mode: 'cheque',
    cheque: { instrument_number: '992244', instrument_date: '2026-05-15', bank_name: 'Advance Bank' },
  });
  assert.equal(r.status, 201, await r.text());
  const vid = f.sqlite.prepare("SELECT id FROM vouchers WHERE type='service_receipt' AND ref='rv-1'").get().id;
  const debit = f.sqlite.prepare('SELECT debit_paise FROM voucher_lines WHERE voucher_id = ? AND account_code = ?').get(vid, '1020');
  assert.equal(debit.debit_paise, 118000);
  const instrument = f.sqlite.prepare("SELECT direction, amount_paise, instrument_last4 FROM cheque_instruments WHERE source_ref = 'rv-1'").get();
  assert.deepEqual({ ...instrument }, { direction: 'received', amount_paise: 118000, instrument_last4: '2244' });
});

test('an exclusive advance adds GST on top of the amount', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const r = await receipt(f, { received_paise: 100000, advance_tax_basis: 'EXCLUSIVE' });
  const out = JSON.parse(await r.text());
  assert.equal(out.taxable_paise, 100000, 'the amount is the taxable value');
  assert.equal(out.tax_paise, 18000);
  assert.equal(out.received_paise, 118000, 'money in = taxable + tax');
});

test('a retried client_ref posts once (idempotent)', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const first = await receipt(f);
  assert.equal(first.status, 201);
  const retry = await receipt(f);
  const txt = await retry.text();
  assert.equal(retry.status, 200, txt);
  assert.equal(JSON.parse(txt).duplicate, true);
  const n = f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type='service_receipt'").get().n;
  assert.equal(n, 1);
});

test('the receipt number uses the RV series', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const out = JSON.parse(await (await receipt(f)).text());
  assert.match(out.receipt_no, /^RV\/\d{2}-\d{2}\/0001$/);
});
