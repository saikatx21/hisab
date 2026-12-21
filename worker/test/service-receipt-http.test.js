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
const serviceReceiptFenceMigration = readFileSync(
  new URL('../migrations/0100_local_primary_writer_service_receipt_fence.sql', import.meta.url), 'utf8',
);

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  sqlite.exec('CREATE TABLE offline_sync_device_events (company_id TEXT NOT NULL, after_json TEXT NOT NULL)');
  sqlite.exec(serviceReceiptFenceMigration);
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

test('legacy receipts compare their persisted payload and cheque retries do not store the number in the fingerprint', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const cheque = { instrument_number: '992244', instrument_date: '2026-05-15', bank_name: 'Advance Bank' };
  const first = await receipt(f, { receipt_mode: 'cheque', cheque });
  assert.equal(first.status, 201, await first.text());
  const stored = f.sqlite.prepare('SELECT request_fingerprint FROM service_receipts WHERE client_ref = ?').get('rv-1');
  assert.match(stored.request_fingerprint, /^[a-f0-9]{64}$/);
  assert.equal(stored.request_fingerprint.includes(cheque.instrument_number), false);
  const exact = await receipt(f, { receipt_mode: 'cheque', cheque });
  assert.equal(exact.status, 200, await exact.text());
  const changedNumber = await receipt(f, {
    receipt_mode: 'cheque',
    cheque: { ...cheque, instrument_number: '882244' },
  });
  assert.equal(changedNumber.status, 409, await changedNumber.text());

  f.sqlite.prepare('UPDATE service_receipts SET request_fingerprint = NULL WHERE client_ref = ?').run('rv-1');
  const legacyExact = await receipt(f, { receipt_mode: 'cheque', cheque });
  assert.equal(legacyExact.status, 200, await legacyExact.text());
  const legacyChanged = await receipt(f, { receipt_mode: 'cheque', cheque: { ...cheque, bank_name: 'Other Bank' } });
  assert.equal(legacyChanged.status, 409, await legacyChanged.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type = 'service_receipt'").get().n, 1);
});

test('distinct company receipt refs remain isolated and retries preserve the first payload', async t => {
  const f = fixture(t);
  const companyA = 'default';
  const companyB = 'receipt-company-b';
  await confirmFramework(f);

  const firstA = await receipt(f, { client_ref: 'receipt-a', received_paise: 118000 });
  assert.equal(firstA.status, 201, await firstA.text());
  f.env.COMPANY_ID = companyB;
  await confirmFramework(f);
  const series = await f.call('/settings', { method: 'PUT', body: { receipt_voucher_series: 'RB' } });
  assert.equal(series.status, 200, await series.text());
  const firstB = await receipt(f, {
    client_ref: 'receipt-b', received_paise: 236000, receipt_mode: 'cash',
  });
  assert.equal(firstB.status, 201, await firstB.text());

  f.env.COMPANY_ID = companyA;
  const retryA = await receipt(f, { client_ref: 'receipt-a', received_paise: 118000 });
  const retryAText = await retryA.text();
  assert.equal(retryA.status, 200, retryAText);
  assert.equal(JSON.parse(retryAText).duplicate, true);
  const changedA = await receipt(f, { client_ref: 'receipt-a', received_paise: 59000 });
  const changedAText = await changedA.text();
  assert.equal(changedA.status, 409, changedAText, 'a changed same-company retry conflicts');

  f.env.COMPANY_ID = companyB;
  const retryB = await receipt(f, {
    client_ref: 'receipt-b', received_paise: 236000, receipt_mode: 'cash',
  });
  const retryBText = await retryB.text();
  assert.equal(retryB.status, 200, retryBText);
  assert.equal(JSON.parse(retryBText).duplicate, true);
  const changedB = await receipt(f, {
    client_ref: 'receipt-b', received_paise: 59000, receipt_mode: 'cash',
  });
  const changedBText = await changedB.text();
  assert.equal(changedB.status, 409, changedBText, 'a changed same-company retry conflicts');

  const saved = f.sqlite.prepare(`
    SELECT r.client_ref, r.company_id, r.received_paise,
           v.company_id AS voucher_company_id, v.ref AS voucher_ref
      FROM service_receipts r JOIN vouchers v
        ON v.company_id = r.company_id AND v.type = 'service_receipt' AND v.ref = r.client_ref
     WHERE r.client_ref IN ('receipt-a', 'receipt-b') ORDER BY r.client_ref
  `).all();
  assert.deepEqual(saved.map(row => ({
    client_ref: row.client_ref,
    company_id: row.company_id,
    received_paise: row.received_paise,
    voucher_company_id: row.voucher_company_id,
    voucher_ref: row.voucher_ref,
  })), [
    { client_ref: 'receipt-a', company_id: companyA, received_paise: 118000, voucher_company_id: companyA, voucher_ref: 'receipt-a' },
    { client_ref: 'receipt-b', company_id: companyB, received_paise: 236000, voucher_company_id: companyB, voucher_ref: 'receipt-b' },
  ]);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type = 'service_receipt'").get().n, 2);
});

test('a cross-company client_ref collision returns 409 without creating or revealing a receipt', async t => {
  const f = fixture(t);
  const companyA = 'default';
  const companyB = 'receipt-company-b';
  await confirmFramework(f);

  const firstA = await receipt(f, { client_ref: 'shared-receipt-ref' });
  const firstAText = await firstA.text();
  assert.equal(firstA.status, 201, firstAText);
  const receiptNoA = JSON.parse(firstAText).receipt_no;
  assert.ok(receiptNoA);

  f.env.COMPANY_ID = companyB;
  await confirmFramework(f);
  const collision = await receipt(f, { client_ref: 'shared-receipt-ref', received_paise: 236000 });
  const collisionText = await collision.text();
  assert.equal(collision.status, 409, collisionText);
  assert.ok(!collisionText.includes(receiptNoA), 'company A receipt number must not be disclosed');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM service_receipts').get().n, 1);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type = 'service_receipt'").get().n, 1);

  const saved = f.sqlite.prepare(`
    SELECT r.company_id AS receipt_company_id, r.received_paise,
           v.company_id AS voucher_company_id, v.ref AS voucher_ref
      FROM service_receipts r
      JOIN vouchers v ON v.company_id = r.company_id
                     AND v.type = 'service_receipt' AND v.ref = r.client_ref
     WHERE r.client_ref = 'shared-receipt-ref'
  `).get();
  assert.deepEqual({ ...saved }, {
    receipt_company_id: companyA,
    received_paise: 118000,
    voucher_company_id: companyA,
    voucher_ref: 'shared-receipt-ref',
  });
});

test('a local primary writer owns advance and TDS service receipt routes and direct inserts per company', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events VALUES (?, ?)')
    .run('default', JSON.stringify({ is_primary_writer: true, status: 'active' }));

  for (const body of [
    { client_ref: 'blocked-advance', received_paise: 118000, gst_rate_bps: 1800, receipt_date: '2026-05-15' },
    { is_advance: false, client_ref: 'blocked-tds-receipt' },
  ]) {
    const response = await f.call('/service-receipts', { method: 'POST', body });
    const text = await response.text();
    assert.equal(response.status, 409, text);
    assert.equal(JSON.parse(text).error, 'local_primary_writer_owns_service_receipts');
  }
  assert.throws(
    () => f.sqlite.prepare(`
      INSERT INTO service_receipts (client_ref, company_id, receipt_no, receipt_mode)
      VALUES ('blocked-sql', 'default', 'RV/26-27/9999', 'bank')
    `).run(),
    /local_primary_writer_owns_service_receipts/,
  );
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM service_receipts').get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type = 'service_receipt'").get().n, 0);

  f.env.COMPANY_ID = 'company-without-writer';
  await confirmFramework(f);
  const allowed = await receipt(f, { client_ref: 'allowed-other-company' });
  assert.equal(allowed.status, 201, await allowed.text());
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM service_receipts').get().n, 1);
});

test('the receipt number uses the RV series', async t => {
  const f = fixture(t);
  await confirmFramework(f);
  const out = JSON.parse(await (await receipt(f)).text());
  assert.match(out.receipt_no, /^RV\/\d{2}-\d{2}\/0001$/);
});
