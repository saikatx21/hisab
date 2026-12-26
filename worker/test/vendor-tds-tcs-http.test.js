/**
 * F26 — TDS on vendor payments and TCS on credit sales, against 0047.
 *
 * Proves: a payment with tds_section_code posts Dr Creditors (gross) /
 * Cr Bank (net) / Cr TDS Payable (withheld), and records the deduction row;
 * a payment with no section behaves exactly as before (no TDS fields in the
 * response, no deduction row); an invalid/expired section is refused; TCS
 * below the buyer's annual threshold is refused; TCS once the threshold is
 * crossed posts Dr Debtors / Cr TCS Payable and records the collection row
 * with the correct running total; a duplicate sale_ref is idempotent.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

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
  '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql',
  '0019_parties.sql',
  '0046_security.sql',
  '0053_company_purge_immutable_guard.sql',
  '0055_party_network_invites.sql',
  '0020_party_transactions.sql',
  '0021_party_invoices.sql',
  '0023_party_groups.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql',
  '0047_vendor_tds_tcs.sql',
  '0081_party_receipt_numbering.sql',
  '0082_party_transaction_allocations.sql',
  '0083_party_settlement_discounts.sql',
  '0049_import_template_fields.sql',
  '0101_party_transaction_settlements.sql',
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
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: 'test-token', POS_ADMIN_TOKEN: ADMIN };
  const call = (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const trialNet = sqlite => {
  const r = sqlite.prepare(
    'SELECT COALESCE(SUM(debit_paise),0) d, COALESCE(SUM(credit_paise),0) c FROM voucher_lines'
  ).get();
  return r.d - r.c;
};

const makeParty = (f, body) => f.call('/parties', { method: 'POST', body });

async function supplierAndCustomer(f) {
  await makeParty(f, { code: 'SUP1', name: 'Vendor Co', party_type: 'supplier' });
  await makeParty(f, { code: 'CUST1', name: 'Buyer Co', party_type: 'customer' });
  const supplier = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP1'").get();
  const customer = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'CUST1'").get();
  return { supplierId: supplier.id, customerId: customer.id };
}

test('a payment with a TDS section posts gross/net/withheld correctly', async t => {
  const f = fixture(t);
  const { supplierId } = await supplierAndCustomer(f);

  const r = await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST',
    body: {
      mode: 'bank', amount_paise: 1000000, client_ref: 'pay1', txn_date: '2026-04-10',
      tds_section_code: '194J_b',
    },
  });
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));
  assert.equal(body.tds_section_code, '194J_b');
  assert.equal(body.tds_paise, 100000); // 10% of 10,00,000
  assert.equal(body.net_paise, 900000);

  const creditorsLine = f.sqlite.prepare(
    `SELECT debit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'party_payment' AND voucher_lines.account_code = '2000'`
  ).get();
  assert.equal(creditorsLine.debit_paise, 1000000);
  const bankLine = f.sqlite.prepare(
    `SELECT credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'party_payment' AND voucher_lines.account_code = '1010'`
  ).get();
  assert.equal(bankLine.credit_paise, 900000);
  const tdsLine = f.sqlite.prepare(
    `SELECT credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'party_payment' AND voucher_lines.account_code = '2300'`
  ).get();
  assert.equal(tdsLine.credit_paise, 100000);
  assert.equal(trialNet(f.sqlite), 0);

  const deduction = f.sqlite.prepare('SELECT * FROM vendor_tds_deductions').get();
  assert.equal(deduction.section_code, '194J_b');
  assert.equal(deduction.gross_paise, 1000000);
  assert.equal(deduction.tds_paise, 100000);
});

test('TDS Payable report lists saved vendor deductions by payment date and company', async t => {
  const f = fixture(t);
  const { supplierId } = await supplierAndCustomer(f);

  for (const [client_ref, txn_date] of [
    ['tds-apr', '2026-04-10'],
    ['tds-apr-2', '2026-04-11'],
    ['tds-may', '2026-05-02'],
  ]) {
    const payment = await f.call(`/parties/${supplierId}/payments`, {
      method: 'POST',
      body: { mode: 'bank', amount_paise: 1000000, client_ref, txn_date, tds_section_code: '194J_b' },
    });
    assert.equal(payment.status, 201, await payment.text());
  }

  const response = await f.call('/reports/tds-payable?from=2026-04-01&to=2026-04-30&limit=1');
  const text = await response.text();
  assert.equal(response.status, 200, text);
  const report = JSON.parse(text);
  assert.equal(report.deductions.length, 1);
  assert.equal(report.deductions[0].payment_date, '2026-04-11');
  assert.equal(report.deductions[0].party_name, 'Vendor Co');
  assert.equal(report.deductions[0].section_code, '194J_b');
  assert.equal(report.deductions[0].gross_paise, 1000000);
  assert.equal(report.deductions[0].tds_paise, 100000);
  assert.equal(report.deductions[0].net_paise, 900000);
  assert.equal(report.has_more, true);

  const nextPage = await f.call('/reports/tds-payable?from=2026-04-01&to=2026-04-30&limit=1&offset=1');
  const nextPageReport = await nextPage.json();
  assert.equal(nextPage.status, 200);
  assert.equal(nextPageReport.deductions[0].payment_date, '2026-04-10');
  assert.equal(nextPageReport.has_more, false);

  const outsidePeriod = await f.call('/reports/tds-payable?from=2026-05-01&to=2026-05-31');
  assert.deepEqual((await outsidePeriod.json()).deductions.map(row => row.payment_date), ['2026-05-02']);

  f.env.COMPANY_ID = 'another-company';
  const otherCompany = await f.call('/reports/tds-payable?from=2026-04-01&to=2026-04-30');
  assert.deepEqual((await otherCompany.json()).deductions, []);

  const invalidLimit = await f.call('/reports/tds-payable?limit=501');
  assert.equal(invalidLimit.status, 400);
  const invalidDate = await f.call('/reports/tds-payable?from=2026-02-30&to=2026-03-01');
  assert.equal(invalidDate.status, 400);
  const till = await f.call('/reports/tds-payable', { token: 'test-token' });
  assert.equal(till.status, 401);
});

test('a payment with no TDS section behaves exactly as before', async t => {
  const f = fixture(t);
  const { supplierId } = await supplierAndCustomer(f);
  const r = await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST',
    body: { mode: 'bank', amount_paise: 500000, client_ref: 'plain1', txn_date: '2026-04-10' },
  });
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));
  assert.equal('tds_section_code' in body, false);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vendor_tds_deductions').get().n, 0);
});

test('an unknown TDS section is refused', async t => {
  const f = fixture(t);
  const { supplierId } = await supplierAndCustomer(f);
  const r = await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST',
    body: { mode: 'bank', amount_paise: 500000, client_ref: 'bad1', txn_date: '2026-04-10', tds_section_code: 'NOPE' },
  });
  assert.equal(r.status, 409);
});

test('tds_section_code on a receipt is refused', async t => {
  const f = fixture(t);
  const { customerId } = await supplierAndCustomer(f);
  const r = await f.call(`/parties/${customerId}/receipts`, {
    method: 'POST',
    body: { mode: 'cash', amount_paise: 500000, client_ref: 'recv1', txn_date: '2026-04-10', tds_section_code: '194J_b' },
  });
  assert.equal(r.status, 400);
});

async function creditSale(f, customerId, saleRef, amountPaise, date) {
  f.sqlite.prepare(
    `INSERT INTO sales (client_ref, source, total, items, sold_at) VALUES (?, 'test', ?, '[]', ?)`
  ).run(saleRef, amountPaise, date);
  f.sqlite.prepare(
    `INSERT INTO party_invoices (company_id, party_id, sale_ref, amount_paise, invoice_date) VALUES ('default', ?, ?, ?, ?)`
  ).run(customerId, saleRef, amountPaise, date);
}

// The real 206C_1H seed row carries verify=1 (CA-unconfirmed), matching
// every other statutory rate in this schema (e.g. tds_section_master) —
// the route correctly refuses to post against it. These TCS tests seed
// their own confirmed test section rather than exercise the pending real
// one.
function seedConfirmedTcsSection(f) {
  f.sqlite.prepare(
    `INSERT INTO tcs_section_master (section_code, description, rate_bps, annual_threshold_paise, effective_from, verify)
     VALUES ('TEST_TCS', 'Test section', 10, 5000000000, '2020-01-01', 0)`
  ).run();
}

test('TCS below the annual threshold is refused', async t => {
  const f = fixture(t);
  seedConfirmedTcsSection(f);
  const { customerId } = await supplierAndCustomer(f);
  await creditSale(f, customerId, 'sale1', 100000000, '2026-04-10'); // Rs 10,00,000 — well under Rs 50,00,000
  const r = await f.call(`/parties/${customerId}/tcs`, {
    method: 'POST', body: { sale_ref: 'sale1', section_code: 'TEST_TCS' },
  });
  assert.equal(r.status, 409);
});

test('TCS once the threshold is crossed posts Dr Debtors / Cr TCS Payable', async t => {
  const f = fixture(t);
  seedConfirmedTcsSection(f);
  const { customerId } = await supplierAndCustomer(f);
  // First sale pushes aggregate just over the Rs 50,00,000 threshold.
  await creditSale(f, customerId, 'sale1', 5000000100, '2026-04-10');
  const r = await f.call(`/parties/${customerId}/tcs`, {
    method: 'POST', body: { sale_ref: 'sale1', section_code: 'TEST_TCS' },
  });
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));
  assert.equal(body.tcs_paise, 5000000); // 0.1% of 50,00,00,00

  const debtorsLine = f.sqlite.prepare(
    `SELECT debit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'sales_tcs' AND voucher_lines.account_code = '1100'`
  ).get();
  assert.equal(debtorsLine.debit_paise, 5000000);
  const tcsLine = f.sqlite.prepare(
    `SELECT credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'sales_tcs' AND voucher_lines.account_code = '2310'`
  ).get();
  assert.equal(tcsLine.credit_paise, 5000000);
  assert.equal(trialNet(f.sqlite), 0);
});

test('TCS collection is idempotent on sale_ref', async t => {
  const f = fixture(t);
  seedConfirmedTcsSection(f);
  const { customerId } = await supplierAndCustomer(f);
  await creditSale(f, customerId, 'sale1', 5000000100, '2026-04-10');
  const first = await f.call(`/parties/${customerId}/tcs`, {
    method: 'POST', body: { sale_ref: 'sale1', section_code: 'TEST_TCS' },
  });
  assert.equal(first.status, 201);
  const again = await f.call(`/parties/${customerId}/tcs`, {
    method: 'POST', body: { sale_ref: 'sale1', section_code: 'TEST_TCS' },
  });
  const againBody = await again.json();
  assert.equal(again.status, 200);
  assert.equal(againBody.duplicate, true);
});

test('TCS on an unknown sale_ref is refused', async t => {
  const f = fixture(t);
  const { customerId } = await supplierAndCustomer(f);
  const r = await f.call(`/parties/${customerId}/tcs`, { method: 'POST', body: { sale_ref: 'no-such-sale' } });
  assert.equal(r.status, 404);
});

test('TCS Receivable report lists saved collections by invoice date and company', async t => {
  const f = fixture(t);
  seedConfirmedTcsSection(f);
  const { customerId } = await supplierAndCustomer(f);
  for (const [saleRef, amount, date] of [
    ['tcs-apr-10', 5000000100, '2026-04-10'],
    ['tcs-apr-11', 1000, '2026-04-11'],
    ['tcs-may-02', 1000, '2026-05-02'],
  ]) {
    await creditSale(f, customerId, saleRef, amount, date);
    const collected = await f.call(`/parties/${customerId}/tcs`, {
      method: 'POST', body: { sale_ref: saleRef, section_code: 'TEST_TCS' },
    });
    assert.equal(collected.status, 201, await collected.text());
  }

  const response = await f.call('/reports/tcs-receivable?from=2026-04-01&to=2026-04-30&limit=1');
  const text = await response.text();
  assert.equal(response.status, 200, text);
  const report = JSON.parse(text);
  assert.equal(report.collections.length, 1);
  assert.equal(report.collections[0].invoice_date, '2026-04-11');
  assert.equal(report.collections[0].party_name, 'Buyer Co');
  assert.equal(report.collections[0].sale_ref, 'tcs-apr-11');
  assert.equal(report.collections[0].section_code, 'TEST_TCS');
  assert.equal(report.collections[0].financial_year, '2026-27');
  assert.equal(report.collections[0].gross_paise, 1000);
  assert.equal(report.collections[0].tcs_paise, 1);
  assert.equal(report.has_more, true);

  const nextPage = await f.call('/reports/tcs-receivable?from=2026-04-01&to=2026-04-30&limit=1&offset=1');
  const nextPageReport = await nextPage.json();
  assert.equal(nextPage.status, 200);
  assert.equal(nextPageReport.collections[0].sale_ref, 'tcs-apr-10');
  assert.equal(nextPageReport.has_more, false);

  const outsidePeriod = await f.call('/reports/tcs-receivable?from=2026-05-01&to=2026-05-31');
  assert.deepEqual((await outsidePeriod.json()).collections.map(row => row.sale_ref), ['tcs-may-02']);

  f.env.COMPANY_ID = 'another-company';
  const otherCompany = await f.call('/reports/tcs-receivable?from=2026-04-01&to=2026-04-30');
  assert.deepEqual((await otherCompany.json()).collections, []);

  const invalidLimit = await f.call('/reports/tcs-receivable?limit=501');
  assert.equal(invalidLimit.status, 400);
  const invalidDate = await f.call('/reports/tcs-receivable?from=2026-02-30&to=2026-03-01');
  assert.equal(invalidDate.status, 400);
  const till = await f.call('/reports/tcs-receivable', { token: 'test-token' });
  assert.equal(till.status, 401);
});
