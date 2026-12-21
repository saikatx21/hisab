import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const defaultBillSettings = {
  legal_name: '', address: '', phone: '', gstin: '', gst_registration: 'regular', bill_format: '58mm',
  print_time_on_invoices: true, print_party_name_on_invoices: true, print_place_of_supply_enabled: true,
  count_label: 'Pcs/Pack', bill_footer: '', bill_footer_enabled: true,
};

const ADMIN = 'admin-token-invoice-counter';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql', '0004_refunds.sql', '0005_actor_identity.sql',
  '0007_sale_payments.sql', '0008_supplier_returns.sql',
  '0026_core_financial_company_scope.sql', '0040_locations.sql',
  '0050_quantity_milliunits.sql',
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
  const env = {
    COMPANY_ID: 'company-a',
    POS_ADMIN_TOKEN: ADMIN,
    POS_TOKEN: 'till-token',
    DB: { prepare: sql => statement(sql) },
  };
  const call = (path, token = ADMIN) => worker.fetch(new Request(`https://worker.test${path}`, {
    headers: { Authorization: `Bearer ${token}` },
  }), env);
  return { sqlite, call };
}

test('offline invoice counter returns next number for the requested IST business date and active company', async t => {
  const f = fixture(t);
  f.sqlite.exec(`
    INSERT INTO invoice_series (company_id, series, fy, last_no)
      VALUES ('company-a', 'A', '26-27', 7), ('company-a', 'RCV', '26-27', 3),
        ('company-a', 'CN', '26-27', 11), ('company-b', 'A', '26-27', 99),
        ('company-b', 'CN', '26-27', 99);
  `);

  const response = await f.call('/offline/invoice-counter?business_date=2027-03-31');
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), {
    business_date: '2027-03-31', financial_year: '26-27', fy_start: '04-01', series: 'A', next_number: 8,
    payment_in_series: 'RCV', payment_in_next_number: 4,
    credit_note_series: 'CN', credit_note_next_number: 12,
    bill_settings: defaultBillSettings,
  });

  const nextYear = await f.call('/offline/invoice-counter?business_date=2027-04-01');
  assert.equal(nextYear.status, 200);
  assert.deepEqual(await nextYear.json(), {
    business_date: '2027-04-01', financial_year: '27-28', fy_start: '04-01', series: 'A', next_number: 1,
    payment_in_series: 'RCV', payment_in_next_number: 1,
    credit_note_series: 'CN', credit_note_next_number: 1,
    bill_settings: defaultBillSettings,
  });
});

test('offline invoice counter rejects public till credentials and malformed dates', async t => {
  const f = fixture(t);
  const unauthorized = await f.call('/offline/invoice-counter', 'till-token');
  assert.equal(unauthorized.status, 401);
  assert.deepEqual(await unauthorized.json(), { error: 'unauthorized' });

  const invalid = await f.call('/offline/invoice-counter?business_date=2027-02-30');
  assert.equal(invalid.status, 400);
  assert.deepEqual(await invalid.json(), { error: 'business_date is invalid' });
});

test('offline invoice counter returns the configured fiscal-year start', async t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO settings (company_id, key, value) VALUES (?, ?, ?)')
    .run('company-a', 'fy_start', '07-01');

  const response = await f.call('/offline/invoice-counter?business_date=2027-07-01');
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), {
    business_date: '2027-07-01', financial_year: '27-28', fy_start: '07-01', series: 'A', next_number: 1,
    payment_in_series: 'RCV', payment_in_next_number: 1,
    credit_note_series: 'CN', credit_note_next_number: 1,
    bill_settings: defaultBillSettings,
  });
});

test('offline invoice counter returns configured company credit-note series and counter', async t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO settings (company_id, key, value) VALUES (?, ?, ?)')
    .run('company-a', 'credit_note_series', 'CRN');
  f.sqlite.prepare('INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, ?)')
    .run('company-a', 'CRN', '26-27', 9);
  f.sqlite.prepare('INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, ?)')
    .run('company-b', 'CRN', '26-27', 99);

  const response = await f.call('/offline/invoice-counter?business_date=2027-03-31');
  const body = await response.json();
  assert.equal(response.status, 200);
  assert.equal(body.credit_note_series, 'CRN');
  assert.equal(body.credit_note_next_number, 10);
});

test('offline invoice counter supplies the authenticated company bill identity and print settings', async t => {
  const f = fixture(t);
  const insert = f.sqlite.prepare('INSERT INTO settings (company_id, key, value) VALUES (?, ?, ?)');
  for (const [key, value] of Object.entries({
    legal_name: 'Navi Stores', address: 'Kolkata', phone: '9000000000', gstin: '19ABCDE1234F1Z5',
    bill_format: 'a4', count_label: 'Box', bill_footer: 'Thank you', print_party_name_on_invoices: '0',
  })) insert.run('company-a', key, value);
  const response = await f.call('/offline/invoice-counter?business_date=2027-03-31');
  const body = await response.json();
  assert.equal(response.status, 200);
  assert.deepEqual(body.bill_settings, {
    ...defaultBillSettings,
    legal_name: 'Navi Stores', address: 'Kolkata', phone: '9000000000', gstin: '19ABCDE1234F1Z5',
    bill_format: 'a4', count_label: 'Box', bill_footer: 'Thank you', print_party_name_on_invoices: false,
  });
});
