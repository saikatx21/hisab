/**
 * Bulk CSV import routes (Phase 6): POST /parties/import and POST /stock/import.
 *
 * Proves: valid rows are created and bad rows are reported (not fatal); a party
 * opening balance posts its voucher; a duplicate code is reported; stock import
 * adds FIFO lots and posts Dr Stock / Cr 3100; unknown items/services are
 * reported; the till token is denied party import.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import * as XLSX from 'xlsx';
import worker from '../src/index.js';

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
  '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql',
  '0019_parties.sql',
  '0046_security.sql',
  '0055_party_network_invites.sql',
  '0020_party_transactions.sql',
  '0021_party_invoices.sql',
  '0022_stock_adjustments.sql',
  '0023_party_groups.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0040_locations.sql',
  '0049_import_template_fields.sql',
  '0050_quantity_milliunits.sql',
  '0051_stock_adjustment_quantity_milli.sql',
  '0109_company_unit_library.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  t.after(() => sqlite.close());

  const metrics = { partyNameLookups: 0, itemNameLookups: 0 };
  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() {
        if (sql.includes('lower(trim(name))') && sql.includes('FROM parties')) metrics.partyNameLookups++;
        if (sql.includes('lower(trim(p.name))') && sql.includes('FROM products')) metrics.itemNameLookups++;
        return { results: sqlite.prepare(sql).all(...params) };
      },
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
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN };
  const call = (path, { token = ADMIN, method = 'GET', csv, bytes, contentType, body, headers: extraHeaders = {} } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    for (const [key, value] of Object.entries(extraHeaders)) headers.set(key, value);
    let payload;
    if (csv !== undefined) { headers.set('Content-Type', 'text/csv'); payload = csv; }
    else if (bytes !== undefined) { headers.set('Content-Type', contentType); payload = bytes; }
    else if (body !== undefined) { headers.set('Content-Type', 'application/json'); payload = JSON.stringify(body); }
    return worker.fetch(new Request(`https://worker.test${path}`, { method, headers, body: payload }), env);
  };
  return { sqlite, env, call, metrics };
}

test('party import batches existing-name lookups and rejects duplicate names in the same file', async t => {
  const f = fixture(t);
  const response = await f.call('/parties/import', {
    method: 'POST',
    csv: 'code,name,party_type\nP1,iPhone,customer\nP2,IPHONE,customer\nP3,Acme,supplier\nP4,Bravo,customer',
  });
  const body = await response.json();
  assert.equal(response.status, 201, JSON.stringify(body));
  assert.equal(body.created, 3);
  assert.equal(f.metrics.partyNameLookups, 1, 'existing party names are read in one batch');
  assert.equal(f.sqlite.prepare('SELECT name FROM parties WHERE code = ?').get('P1').name, 'iPhone');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM parties').get().n, 3);
  assert.ok(body.errors.some(row => row.line === 2 && /duplicate party in file/i.test(row.error)));
});

// --- party import -----------------------------------------------------------

test('party import creates valid rows and reports bad ones', async t => {
  const f = fixture(t);
  const csv = [
    'code,name,party_type,opening_balance_paise,opening_balance_dir,opening_balance_as_on',
    'C1,Alice,customer,,,',
    'C2,Bob,customer,100000,dr,2026-04-01',
    'C3,Bad,vendor,,,',
  ].join('\n');
  const res = await f.call('/parties/import', { method: 'POST', csv });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 2);
  assert.equal(body.errors.length, 1);
  assert.match(body.errors[0].error, /party_type/);
  // both parties exist
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM parties").get().n, 2);
  // C2's opening balance posted a voucher Dr Debtors / Cr 3200
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM vouchers WHERE type='party_opening_balance'").get().n, 1);
  const net = f.sqlite.prepare('SELECT COALESCE(SUM(debit_paise),0)-COALESCE(SUM(credit_paise),0) d FROM voucher_lines').get().d;
  assert.equal(net, 0, 'trial balance nets to zero');
});

test('party import accepts only a name and defaults an omitted type to customer', async t => {
  const f = fixture(t);
  const res = await f.call('/parties/import?party_type=supplier', {
    method: 'POST',
    csv: 'Name,Phone,Email\nWalk-in,,',
  });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 1);
  const row = f.sqlite.prepare("SELECT code, party_type, phone, email FROM parties WHERE name='Walk-in'").get();
  assert.match(row.code, /^P-[0-9a-f-]{36}$/i);
  assert.equal(row.party_type, 'customer');
  assert.equal(row.phone, null);
  assert.equal(row.email, null);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM vouchers WHERE type='party_opening_balance'").get().n, 0);
});

test('party import preview classifies create/update rows without writing parties or vouchers', async t => {
  const f = fixture(t);
  const manual = await f.call('/parties', { method: 'POST', body: {
    code: 'MANUAL', name: 'Existing Party', party_type: 'customer', phone: '1112223333',
  } });
  assert.equal(manual.status, 201, await manual.text());
  const before = f.sqlite.prepare('SELECT COUNT(*) n FROM parties').get().n;
  const csv = 'Name*,Contact No.\nExisting Party,,\nNew Party,9998887777';
  const res = await f.call('/parties/import?preview=1', { method: 'POST', csv });
  const body = await res.json();
  assert.equal(res.status, 200, JSON.stringify(body));
  assert.equal(body.preview, true);
  assert.deepEqual(body.actions.map(row => row.action), ['update', 'new']);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM parties').get().n, before);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM vouchers WHERE type='party_opening_balance'").get().n, 0);
});

test('party import preview reports an existing party type conflict before import', async t => {
  const f = fixture(t);
  const existing = await f.call('/parties', { method: 'POST', body: {
    code: 'CUSTOMER', name: 'Same Name', party_type: 'customer',
  } });
  assert.equal(existing.status, 201, await existing.text());

  const response = await f.call('/parties/import?preview=1', {
    method: 'POST', csv: 'Name*,Party Type\nSame Name,supplier',
  });
  const body = await response.json();
  assert.equal(response.status, 200, JSON.stringify(body));
  assert.deepEqual(body.actions.map(row => row.action), ['error']);
  assert.equal(body.errors.length, 1);
  assert.match(body.errors[0].error, /classification differs/);
  assert.equal(f.sqlite.prepare("SELECT party_type FROM parties WHERE code='CUSTOMER'").get().party_type, 'customer');
});

test('reimporting a party updates supplied fields, preserves blanks, and never posts opening balance twice', async t => {
  const f = fixture(t);
  const first = 'Name*,Dr/Cr,Contact No.,Email ID,Address,Opening Balance,Opening Date (dd/MM/yyyy)\nAcme,DR,9876543210,old@example.test,Old Road,125.50,01/04/2026';
  const created = await f.call('/parties/import', { method: 'POST', csv: first });
  const createdBody = await created.json();
  assert.equal(created.status, 201, JSON.stringify(createdBody));
  assert.equal(createdBody.created, 1);

  const second = 'Name*,Dr/Cr,Contact No.,Email ID,Address,Opening Balance,Opening Date (dd/MM/yyyy)\n acme ,,,,New Road,,';
  const updated = await f.call('/parties/import', { method: 'POST', csv: second });
  const updatedBody = await updated.json();
  assert.equal(updated.status, 201, JSON.stringify(updatedBody));
  assert.equal(updatedBody.created, 0);
  assert.equal(updatedBody.updated, 1);
  const stored = f.sqlite.prepare('SELECT name, party_type, phone, email, billing_address, opening_balance_paise, opening_balance_dir FROM parties').get();
  assert.deepEqual(Object.values(stored), ['acme', 'customer', '9876543210', 'old@example.test', 'New Road', 12550, 'dr']);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM parties').get().n, 1);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM vouchers WHERE type='party_opening_balance'").get().n, 1);
});

test('demo party workbook headers import opening balances when a direction is selected', async t => {
  const f = fixture(t);
  const sheet = XLSX.utils.aoa_to_sheet([
    ['Name*', 'Contact No.', 'Email ID', 'Address', 'Opening Balance',
      'Opening Date (dd/MM/yyyy)', 'Opening Date (dd/MM/yyyy)', 'Opening Date (dd/MM/yyyy)', 'Shipping Address'],
    ['Demo Customer', '', '', '', 1250.50, '25/04/2026', '25/04/2026', '25/04/2026', ''],
  ]);
  const bytes = XLSX.write({ SheetNames: ['Sheet1'], Sheets: { Sheet1: sheet } }, { type: 'buffer', bookType: 'xlsx' });

  const missingDirection = await f.call('/parties/import?opening_balance_dir=none', {
    method: 'POST', bytes, contentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  });
  const missingBody = await missingDirection.json();
  assert.equal(missingDirection.status, 400);
  assert.match(missingBody.errors[0].error, /opening_balance_paise must be 0/);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM parties').get().n, 0);

  const selectedDirection = await f.call('/parties/import?opening_balance_dir=dr', {
    method: 'POST', bytes, contentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  });
  const selectedBody = await selectedDirection.json();
  assert.equal(selectedDirection.status, 201, JSON.stringify(selectedBody));
  assert.equal(selectedBody.created, 1);
  const party = f.sqlite.prepare("SELECT party_type, opening_balance_paise, opening_balance_dir, opening_balance_as_on FROM parties WHERE name='Demo Customer'").get();
  assert.equal(party.party_type, 'customer');
  assert.equal(party.opening_balance_paise, 125050);
  assert.equal(party.opening_balance_dir, 'dr');
  assert.equal(party.opening_balance_as_on, '2026-04-25');
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM vouchers WHERE type='party_opening_balance'").get().n, 1);
});

test('party import accepts the provided demo sheet with duplicate opening-date columns', async t => {
  const f = fixture(t);
  const sheet = XLSX.utils.aoa_to_sheet([
    ['Name*', 'Contact No.', 'Email ID', 'Address', 'Opening Balance', 'Opening Date (dd/MM/yyyy)', 'Opening Date (dd/MM/yyyy)', 'Opening Date (dd/MM/yyyy)', 'Shipping Address'],
    ['Party 1', '1234567890', 'abc@xyz.com', 'XYZ Street, Bangalore', '200', '26/08/2016', '26/08/2017', '26/08/2018', 'XYZ Street, Bangalore'],
    ['Party 2', '1234567891', 'abc1@xyz.com', 'XYZ Street, Bangalore', '300', '08/08/2016', '08/08/2017', '08/08/2018', 'XYZ Street, Bangalore'],
    ['Party 3', '1234567892', 'abc2@xyz.com', 'XYZ Street, Bangalore', '400', '26/08/2016', '26/08/2017', '26/08/2018', 'XYZ Street, Bangalore'],
    ['Party 4', '1234567893', 'abc3@xyz.com', 'XYZ Street, Bangalore', '500', '08/08/2016', '08/08/2017', '08/08/2018', 'XYZ Street, Bangalore'],
    ['Party 5', '1234567894', 'abc4@xyz.com', 'XYZ Street, Bangalore', '600', '26/08/2016', '26/08/2017', '26/08/2018', 'XYZ Street, Bangalore'],
  ]);
  const bytes = XLSX.write({ SheetNames: ['Sheet1'], Sheets: { Sheet1: sheet } }, { type: 'buffer', bookType: 'xls' });
  const res = await f.call('/parties/import?opening_balance_dir=dr', {
    method: 'POST', bytes, contentType: 'application/vnd.ms-excel',
  });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 5);
  const party = f.sqlite.prepare("SELECT opening_balance_paise, opening_balance_dir, opening_balance_as_on FROM parties WHERE name='Party 1'").get();
  assert.deepEqual(Object.values(party), [20000, 'dr', '2016-08-26']);
});

test('party import reports a duplicate code without aborting the batch', async t => {
  const f = fixture(t);
  await f.call('/parties/import', { method: 'POST', csv: 'code,name,party_type\nC1,Alice,customer' });
  const res = await f.call('/parties/import', { method: 'POST', csv: 'code,name,party_type\nC1,Dup,customer\nC9,New,customer' });
  const body = await res.json();
  assert.equal(body.created, 1, 'the new one is created');
  assert.equal(body.created_codes[0], 'C9');
  assert.ok(body.errors.some(e => e.code === 'C1'), 'the duplicate is reported');
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM parties").get().n, 2);
});

test('party import accepts a JSON { csv } body too', async t => {
  const f = fixture(t);
  const res = await f.call('/parties/import', { method: 'POST', body: { csv: 'code,name,party_type\nJ1,Json,customer' } });
  const body = await res.json();
  assert.equal(body.created, 1);
});

test('the till token cannot bulk-import parties', async t => {
  const f = fixture(t);
  const res = await f.call('/parties/import', { token: TOKEN, method: 'POST', csv: 'code,name,party_type\nC1,Alice,customer' });
  assert.equal(res.status, 401);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM parties').get().n, 0);
});

// --- item import ------------------------------------------------------------

test('item import batches existing-name lookups for multiple rows', async t => {
  const f = fixture(t);
  const csv = 'name,kind,price_paise,purchase_price_paise,gst_rate_bps,unit,tax_code,opening_stock_qty\nOne,good,1000,500,0,PCS,1001,0\nTwo,good,1000,500,0,PCS,1001,0\nThree,good,1000,500,0,PCS,1001,0';
  const response = await f.call('/items/import', { method: 'POST', csv });
  const body = await response.json();
  assert.equal(response.status, 201, JSON.stringify(body));
  assert.equal(body.created, 3);
  assert.equal(f.metrics.itemNameLookups, 1, 'existing item names are read in one batch');
});

test('item import creates valid catalogue rows and reports row errors', async t => {
  const f = fixture(t);
  const csv = [
    'id,name,kind,price_paise,purchase_price_paise,gst_rate_bps,unit,tax_code,code,barcode,price_mode,category,billing_basis,opening_stock_qty',
    'soap,Hand Soap,good,12500,8000,500,PCS,3401,101,89012345,inclusive,household,,0',
    'consult,Consulting,service,250000,100000,1800,NA,998314,102,,exclusive,services,fixed,0',
    'nohsn,Missing HSN,good,1000,500,500,PCS,,,,,,,0',
    'bad,Bad Price,good,10.5,100,500,PCS,3401,,,,,,0',
  ].join('\n');
  const res = await f.call('/items/import', { method: 'POST', csv });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 3);
  assert.equal(body.created_ids.length, 3);
  assert.ok(body.created_ids.every(id => /^item-[0-9a-f-]{36}$/.test(id)));
  assert.equal(body.errors.length, 1);
  assert.equal(body.errors[0].line, 4);
  assert.match(body.errors[0].error, /price/);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM products WHERE name IN ('Hand Soap','Consulting','Missing HSN')").get().n, 3);
  assert.equal(f.sqlite.prepare("SELECT tax_code FROM products WHERE name='Missing HSN'").get().tax_code, '');
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM vouchers WHERE ref LIKE 'import:%'").get().n, 0);
});

test('item import reports duplicates and keeps another company isolated', async t => {
  const f = fixture(t);
  const csv = 'id,name,kind,price_paise,purchase_price_paise,gst_rate_bps,unit,tax_code,opening_stock_qty\nshared,Shared,good,1000,500,0,PCS,1001,0';
  const first = await f.call('/items/import', { method: 'POST', csv });
  assert.equal(first.status, 201);

  const duplicate = await f.call('/items/import', { method: 'POST', csv });
  const duplicateBody = await duplicate.json();
  assert.equal(duplicate.status, 201);
  assert.equal(duplicateBody.created, 0);
  assert.equal(duplicateBody.skipped, 1);
  assert.equal(duplicateBody.errors.length, 0);

  f.env.COMPANY_ID = 'company-b';
  const otherCompany = await f.call('/items/import', {
    method: 'POST',
    csv: 'id, name, kind, price_paise, purchase_price_paise, gst_rate_bps, unit, tax_code, opening_stock_qty\nother,Other,good,1000,500,0,PCS,1001,0',
  });
  const otherBody = await otherCompany.json();
  assert.equal(otherCompany.status, 201, JSON.stringify(otherBody));
  assert.equal(otherBody.created, 1);
  assert.equal(f.sqlite.prepare("SELECT company_id FROM products WHERE name='Shared'").get().company_id, 'default');
  assert.equal(f.sqlite.prepare("SELECT company_id FROM products WHERE name='Other'").get().company_id, 'company-b');
});

test('till token cannot bulk-import items', async t => {
  const f = fixture(t);
  const res = await f.call('/items/import', {
    token: TOKEN,
    method: 'POST',
    csv: 'id,name,kind,price_paise,purchase_price_paise,gst_rate_bps,unit,tax_code\nsoap,Soap,good,1000,500,0,PCS,1001',
  });
  assert.equal(res.status, 401);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM products WHERE name='Soap'").get().n, 0);
});

test('an item import with headers but no data rows is a 400', async t => {
  const f = fixture(t);
  const res = await f.call('/items/import', { method: 'POST', csv: 'id,name,price_paise' });
  assert.equal(res.status, 400);
});

test('item import reads an XLSX workbook through the same validator and creator', async t => {
  const f = fixture(t);
  const sheet = XLSX.utils.aoa_to_sheet([
    ['id', 'name', 'kind', 'price_paise', 'purchase_price_paise', 'gst_rate_bps', 'unit', 'tax_code', 'opening_stock_qty'],
    ['workbook_item', 'Workbook Item', 'good', 2500, 1000, 500, 'PCS', '1001', 0],
  ]);
  const bytes = XLSX.write({ SheetNames: ['Items'], Sheets: { Items: sheet } }, { type: 'buffer', bookType: 'xlsx' });
  const res = await f.call('/items/import', {
    method: 'POST', bytes, contentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.match(body.created_ids[0], /^item-[0-9a-f-]{36}$/);
  assert.equal(f.sqlite.prepare("SELECT id FROM products WHERE name='Workbook Item'").get().id, body.created_ids[0]);
});

test('item import accepts the provided demo-sheet headers and tax labels', async t => {
  const f = fixture(t);
  const sheet = XLSX.utils.aoa_to_sheet([
    ['Item Code', 'Item Name', 'HSN', 'Sale Price', 'Purchase Price', 'Discount Type', 'Sale Discount', 'Opening Stock Quantity', 'Minimum Stock Quantity', 'Item Location', 'Tax Rate', 'Tax Inclusive'],
    ['a101', 'Item 1', 'H001', '5', '4', 'Discount Amount', '1', '20', '5', 'Store 1', 'IGST@0%', 'N'],
  ]);
  const bytes = XLSX.write({ SheetNames: ['Sheet0'], Sheets: { Sheet0: sheet } }, { type: 'buffer', bookType: 'xls' });
  const res = await f.call('/items/import', { method: 'POST', bytes, contentType: 'application/vnd.ms-excel' });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 1);
  const row = f.sqlite.prepare("SELECT id, price, purchase_price_paise, gst_rate_bps, tax_code FROM products WHERE name='Item 1'").get();
  assert.match(row.id, /^item-[0-9a-f-]{36}$/);
  assert.deepEqual([row.price, row.purchase_price_paise, row.gst_rate_bps, row.tax_code], [500, 400, 0, '']);
  assert.equal(body.warnings.length, 1);
  assert.match(body.warnings[0].warning, /left blank/);
  assert.equal(f.sqlite.prepare('SELECT qty_remaining FROM stock_lots WHERE product_id=?').get(row.id).qty_remaining, 20);
});

test('item stock quantity header accepts both workbook capitalizations and title rows', async t => {
  const f = fixture(t);
  const csv = [
    'Generated on: 28/11/2026',
    '',
    'Unique ID,Item Name,Sale Price,Purchase Price,Item Stock quantity,Item Stock Value,Item Category',
    'ignored,Quantity Lowercase,10.00,5.00,0,12.00,',
    '',
  ].join('\n');
  const response = await f.call('/items/import', { method: 'POST', csv });
  const body = await response.json();
  assert.equal(response.status, 201, JSON.stringify(body));
  assert.equal(body.created, 1);
  assert.equal(body.warnings.length, 1, 'nonzero value with zero quantity is reported and ignored');
  assert.equal(f.sqlite.prepare("SELECT stock FROM products WHERE name='Quantity Lowercase'").get().stock, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_lots WHERE product_id = ?').get(body.created_ids[0]).n, 0);
});

test('item import rejects a missing stock quantity but accepts a zero quantity', async t => {
  const f = fixture(t);
  const csv = [
    'Item Name,Sale Price,Purchase Price,Item Stock Qty',
    'Missing Quantity,10.00,5.00,',
    'Zero Quantity,0,0,0',
  ].join('\n');
  const response = await f.call('/items/import', { method: 'POST', csv });
  const body = await response.json();
  assert.equal(response.status, 201, JSON.stringify(body));
  assert.equal(body.created, 1);
  assert.equal(body.errors.length, 1);
  assert.equal(body.errors[0].line, 1);
  assert.match(body.errors[0].error, /stock qty is required/i);
  assert.equal(f.sqlite.prepare("SELECT price FROM products WHERE name='Zero Quantity'").get().price, 0);
});

test('item template import stores optional fields and posts opening stock through FIFO and ledger', async t => {
  const f = fixture(t);
  const csv = [
    'Product ID,Item Code,Item Name,HSN,Sale Price,Purchase Price,Discount Type,Sale Discount,Opening Stock Quantity,Minimum Stock Quantity,Item Location,Tax Rate,Tax Inclusive',
    ',731,Template Item,4901,12.50,8.00,Some type,5.5,3,2,Front,5%,Yes',
  ].join('\n');
  const res = await f.call('/items/import', { method: 'POST', csv });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created_ids.length, 1);
  const itemId = body.created_ids[0];
  assert.match(itemId, /^item-[0-9a-f-]{36}$/);
  const item = f.sqlite.prepare("SELECT purchase_price_paise, discount_type, sale_discount, minimum_stock_qty, default_location_id FROM products WHERE id=?").get(itemId);
  assert.equal(item.purchase_price_paise, 800);
  assert.equal(item.discount_type, 'Some type');
  assert.equal(item.sale_discount, '5.5');
  assert.equal(item.minimum_stock_qty, 2);
  assert.equal(f.sqlite.prepare("SELECT name FROM locations WHERE id=?").get(item.default_location_id).name, 'Front');
  const lot = f.sqlite.prepare('SELECT qty_remaining, cost_remaining_paise FROM stock_lots WHERE product_id=?').get(itemId);
  assert.equal(lot.qty_remaining, 3);
  assert.equal(lot.cost_remaining_paise, 2400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers WHERE narration=?').get(`Opening stock ${itemId}`).n, 1);
  const net = f.sqlite.prepare('SELECT COALESCE(SUM(debit_paise),0)-COALESCE(SUM(credit_paise),0) d FROM voucher_lines').get().d;
  assert.equal(net, 0);
});

test('unified item sheet issues an app ID and posts the sheet total stock value', async t => {
  const f = fixture(t);
  const csv = [
    'Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category',
    ',Unified Import Item,125.00,80.00,3,210.00,Stationery',
  ].join('\n');
  const res = await f.call('/items/import', { method: 'POST', csv });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 1);
  assert.match(body.created_ids[0], /^item-[0-9a-f-]{36}$/);
  const product = f.sqlite.prepare('SELECT name, price, purchase_price_paise, category FROM products WHERE id=?').get(body.created_ids[0]);
  assert.deepEqual(Object.values(product), ['Unified Import Item', 12500, 8000, 'Stationery']);
  const lot = f.sqlite.prepare('SELECT qty_remaining, cost_remaining_paise FROM stock_lots WHERE product_id=?').get(body.created_ids[0]);
  assert.deepEqual(Object.values(lot), [3, 21000]);
  const net = f.sqlite.prepare('SELECT COALESCE(SUM(debit_paise),0)-COALESCE(SUM(credit_paise),0) d FROM voucher_lines').get().d;
  assert.equal(net, 0);
});

test('item import accepts three-decimal opening quantities and persists exact milli-units', async t => {
  const f = fixture(t);
  const csv = [
    'Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category',
    ',Fractional Opening,125.00,80.00,0.9,72.00,Stationery',
  ].join('\n');
  const res = await f.call('/items/import', { method: 'POST', csv });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 1);
  const lot = f.sqlite.prepare('SELECT qty_remaining, qty_remaining_milli, cost_remaining_paise FROM stock_lots WHERE product_id=?').get(body.created_ids[0]);
  assert.deepEqual(Object.values(lot), [0.9, 900, 7200]);
  assert.equal(f.sqlite.prepare('SELECT SUM(debit_paise) d FROM voucher_lines').get().d, 7200);
});

test('unified item import ignores sheet IDs and preserves the ID of a matched existing item', async t => {
  const f = fixture(t);
  f.sqlite.prepare("INSERT INTO products (id,name,price,stock,category,kind) VALUES ('hisab-assigned-id','Existing Item',500,0,'general','good')").run();
  const csv = [
    'Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category',
    'untrusted-sheet-id,Existing Item,125.00,80.00,0,0,Stationery',
    'another-untrusted-id,New Item,125.00,80.00,0,0,Stationery',
  ].join('\n');
  const res = await f.call('/items/import', { method: 'POST', csv });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 1);
  assert.equal(body.skipped, 1);
  const stored = f.sqlite.prepare("SELECT id FROM products WHERE name='Existing Item'").get();
  assert.equal(stored.id, 'hisab-assigned-id');
  assert.ok(!['untrusted-sheet-id', 'another-untrusted-id'].includes(body.created_ids[0]));
  assert.match(body.created_ids[0], /^item-[0-9a-f-]{36}$/);
});

test('zero-quantity item does not post sheet stock value or reject the item', async t => {
  const f = fixture(t);
  const vouchersBefore = f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n;
  const lotsBefore = f.sqlite.prepare('SELECT COUNT(*) n FROM stock_lots').get().n;
  const csv = [
    'Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category',
    'untrusted-id,Zero Stock Item,125.00,80.00,0,210.00,Stationery',
  ].join('\n');
  const res = await f.call('/items/import', { method: 'POST', csv });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 1);
  assert.match(body.warnings[0].warning, /ignored because Item Stock Qty is 0/);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_lots').get().n, lotsBefore);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, vouchersBefore);
});

test('item import preview identifies name-matched updates and new rows without writing', async t => {
  const f = fixture(t);
  f.sqlite.prepare("INSERT INTO products (id,name,price,stock,category,kind,purchase_price_paise) VALUES ('server-id','Preview Existing',10000,0,'old','good',8000)").run();
  const before = f.sqlite.prepare('SELECT COUNT(*) n FROM products').get().n;
  const csv = [
    'Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category',
    'untrusted-id,Preview Existing,120.00,80.00,0,0,new',
    ',Preview New,0,0,0,123.45,',
  ].join('\n');
  const response = await f.call('/items/import?preview=1', { method: 'POST', csv });
  const body = await response.json();
  assert.equal(response.status, 200, JSON.stringify(body));
  assert.equal(body.preview, true);
  assert.equal(body.actions[0].action, 'update');
  assert.equal(body.actions[0].id, 'server-id');
  assert.equal(body.actions[1].action, 'new');
  assert.match(body.actions[1].id, /^item-/);
  assert.notEqual(body.actions[1].id, 'untrusted-id');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM products').get().n, before);
  assert.equal(f.sqlite.prepare("SELECT price FROM products WHERE id='server-id'").get().price, 10000);
});

test('item import preview reports invalid existing-item reconciliation rows before any write', async t => {
  const f = fixture(t);
  f.sqlite.prepare("INSERT INTO products (id,name,price,stock,category,kind,purchase_price_paise) VALUES ('service-id','Existing Service',10000,0,'old','service',8000)").run();
  const csv = [
    'Item Name,Sale Price,Purchase Price,Item Stock Qty',
    'Existing Service,120.00,80.00,1',
  ].join('\n');

  const response = await f.call('/items/import?preview=1&reconcile_stock=1', { method: 'POST', csv });
  const body = await response.json();
  assert.equal(response.status, 200, JSON.stringify(body));
  assert.equal(body.preview, true);
  assert.equal(body.actions.length, 0);
  assert.equal(body.errors.length, 1);
  assert.match(body.errors[0].error, /service cannot hold stock/);
  assert.equal(f.sqlite.prepare("SELECT price FROM products WHERE id='service-id'").get().price, 10000);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM stock_adjustments').get().n, 0);
});

test('existing item keeps its app ID, updates supplied master fields, and reconciles stock only when requested', async t => {
  const f = fixture(t);
  f.sqlite.prepare("INSERT INTO products (id,name,price,stock,category,kind,purchase_price_paise) VALUES ('existing-unified','Existing Unified',10000,0,'old','good',8000)").run();
  const seeded = await f.call('/stock-adjustments', { method: 'POST', body: {
    product_id: 'existing-unified', direction: 'in', qty: 2, cost_paise: 16000,
    reason: 'found', client_ref: 'unified-import-seed', txn_date: '2026-04-10',
  } });
  assert.equal(seeded.status, 201, await seeded.text());
  const csv = [
    'Unique ID,Item Name,Sale Price,Purchase Price,Item Stock Qty,Item Stock Value,Item Category',
    ',Existing Unified,120.00,80.00,5,500.00,New Category',
  ].join('\n');

  const skippedResponse = await f.call('/items/import', { method: 'POST', csv });
  const skippedBody = await skippedResponse.json();
  assert.equal(skippedResponse.status, 201, JSON.stringify(skippedBody));
  assert.equal(skippedBody.created, 0);
  assert.equal(skippedBody.skipped, 1);
  assert.equal(skippedBody.updated, 1);
  assert.equal(f.sqlite.prepare("SELECT SUM(qty_remaining) q FROM stock_lots WHERE product_id='existing-unified'").get().q, 2);

  const reconciledResponse = await f.call('/items/import?reconcile_stock=1', { method: 'POST', csv });
  const reconciledBody = await reconciledResponse.json();
  assert.equal(reconciledResponse.status, 201, JSON.stringify(reconciledBody));
  assert.equal(reconciledBody.reconciled, 1);
  assert.equal(reconciledBody.value_mismatches.length, 1);
  assert.equal(f.sqlite.prepare("SELECT SUM(qty_remaining) q FROM stock_lots WHERE product_id='existing-unified'").get().q, 5);
  assert.equal(f.sqlite.prepare("SELECT SUM(cost_remaining_paise) v FROM stock_lots WHERE product_id='existing-unified'").get().v, 40000,
    'sheet value mismatch is reported while FIFO remains authoritative');
  // Simulate a lost client response: the user repeats the same import after
  // the first request committed. Reconciliation is quantity-targeted, so this
  // retry must not post a second stock adjustment.
  const retryResponse = await f.call('/items/import?reconcile_stock=1', { method: 'POST', csv });
  const retryBody = await retryResponse.json();
  assert.equal(retryResponse.status, 201, JSON.stringify(retryBody));
  assert.equal(retryBody.reconciled, 0);
  assert.equal(retryBody.unchanged, 1);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM stock_adjustments WHERE product_id='existing-unified'").get().n, 2,
    'one seed adjustment and one reconciliation remain after retry');
  assert.equal(f.sqlite.prepare("SELECT SUM(qty_remaining) q FROM stock_lots WHERE product_id='existing-unified'").get().q, 5);
  assert.equal(
    f.sqlite.prepare('SELECT COALESCE(SUM(debit_paise),0)-COALESCE(SUM(credit_paise),0) net FROM voucher_lines').get().net,
    0,
    'ledger remains balanced after retry',
  );
  const master = f.sqlite.prepare("SELECT id, price, purchase_price_paise, category FROM products WHERE id='existing-unified'").get();
  assert.deepEqual(Object.values(master), ['existing-unified', 12000, 8000, 'New Category'],
    'the app ID remains stable while sheet master values are updated');
});

test('inactivating a stocked item hides it from sales but preserves its stock value', async t => {
  const f = fixture(t);
  const created = await f.call('/items', { method: 'POST', body: {
    id: 'inactive-stocked-item', name: 'Inactive Stocked Item', kind: 'good', price: 1000,
    purchase_price_paise: 200, opening_stock_qty: 5, category: 'general', tax_code: '1234',
  } });
  assert.equal(created.status, 201, await created.text());
  const voucherCountBefore = f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n;
  const ledgerBefore = f.sqlite.prepare(
    'SELECT COALESCE(SUM(debit_paise),0) debits, COALESCE(SUM(credit_paise),0) credits FROM voucher_lines'
  ).get();

  const deactivated = await f.call('/items/inactive-stocked-item', { method: 'DELETE' });
  assert.equal(deactivated.status, 200, await deactivated.text());
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, voucherCountBefore);
  assert.deepEqual(
    f.sqlite.prepare('SELECT COALESCE(SUM(debit_paise),0) debits, COALESCE(SUM(credit_paise),0) credits FROM voucher_lines').get(),
    ledgerBefore,
    'changing sale availability does not post to the ledger',
  );

  const directSale = await f.call('/sales', { method: 'POST', body: {
    client_ref: 'inactive-stocked-direct-sale', source: 'web', total: 1000,
    items: [{ id: 'inactive-stocked-item', name: 'Inactive Stocked Item', price: 1000, qty: 1 }],
  } });
  assert.equal(directSale.status, 400, await directSale.text());

  const tillItems = await (await f.call('/items')).json();
  assert.ok(!tillItems.some(item => item.id === 'inactive-stocked-item'));
  const adminItems = await (await f.call('/items?all=1')).json();
  const item = adminItems.find(row => row.id === 'inactive-stocked-item');
  assert.equal(item.is_active, 0);
  assert.equal(item.stock, 5);
  assert.equal(item.stock_value_paise, 1000);

  const report = await (await f.call('/reports/stock')).json();
  const reportItem = report.items.find(row => row.id === 'inactive-stocked-item');
  assert.equal(reportItem.is_active, 0);
  assert.equal(reportItem.qty, 5);
  assert.equal(reportItem.value_paise, 1000);
});

test('single item creation stores template fields and posts its opening stock atomically', async t => {
  const f = fixture(t);
  const res = await f.call('/items', { method: 'POST', body: {
    id: 'single-template', name: 'Single Template', kind: 'good', price: 1250,
    gst_rate_bps: 500, unit: 'PCS', tax_code: '4901', price_mode: 'inclusive',
    purchase_price_paise: 800, discount_type: 'percentage', sale_discount: '5',
    opening_stock_qty: 3, minimum_stock_qty: 2, item_location: 'Front',
  } });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  const product = f.sqlite.prepare("SELECT purchase_price_paise, discount_type, sale_discount, minimum_stock_qty FROM products WHERE id='single-template'").get();
  assert.deepEqual(Object.values(product), [800, 'percentage', '5', 2]);
  const lot = f.sqlite.prepare("SELECT qty_remaining, cost_remaining_paise FROM stock_lots WHERE product_id='single-template'").get();
  assert.deepEqual(Object.values(lot), [3, 2400]);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM vouchers WHERE narration='Opening stock single-template'").get().n, 1);
});

test('single item creation accepts fractional opening stock', async t => {
  const f = fixture(t);
  const res = await f.call('/items', { method: 'POST', body: {
    id: 'fractional-single', name: 'Fractional Single', price: 12500,
    purchase_price_paise: 8000, opening_stock_qty: 3.25, category: 'general', tax_code: '1234',
  } });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  const lot = f.sqlite.prepare('SELECT qty_remaining, qty_remaining_milli, cost_remaining_paise FROM stock_lots WHERE product_id=?').get('fractional-single');
  assert.deepEqual(Object.values(lot), [3.25, 3250, 26000]);
});

test('party template import honors a type in the sheet and an opening direction option', async t => {
  const f = fixture(t);
  const csv = [
    'Name*,Party Type,Contact No.,Email ID,Address,Opening Balance,Opening Date (dd/MM/yyyy),Shipping Address',
    'North Store,supplier,9876543210,north@example.test,1 Main Road,1250.50,25/04/2026,2 Delivery Road',
  ].join('\n');
  const res = await f.call('/parties/import?party_type=supplier&opening_balance_dir=cr', { method: 'POST', csv });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  const party = f.sqlite.prepare("SELECT party_type, opening_balance_paise, opening_balance_dir, opening_balance_as_on, shipping_address FROM parties WHERE name='North Store'").get();
  assert.equal(party.party_type, 'supplier');
  assert.equal(party.opening_balance_paise, 125050);
  assert.equal(party.opening_balance_dir, 'cr');
  assert.equal(party.opening_balance_as_on, '2026-04-25');
  assert.equal(party.shipping_address, '2 Delivery Road');
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM vouchers WHERE type='party_opening_balance'").get().n, 1);
});

test('party Dr/Cr import assigns customer/debtor and supplier/creditor per row', async t => {
  const f = fixture(t);
  const sheet = XLSX.utils.aoa_to_sheet([
    ['Name*', 'Dr/Cr', 'Contact No.', 'Email ID', 'Address', 'Opening Balance', 'Opening Date (dd/MM/yyyy)', 'Shipping Address'],
    ['Debtor Row', 'DR', '', '', '', '100.00', '25/04/2026', ''],
    ['Creditor Row', 'CR', '', '', '', '50.00', '25/04/2026', ''],
  ]);
  const bytes = XLSX.write({ SheetNames: ['Parties'], Sheets: { Parties: sheet } }, { type: 'buffer', bookType: 'xls' });
  const res = await f.call('/parties/import?opening_balance_dir=dr', {
    method: 'POST', bytes, contentType: 'application/vnd.ms-excel',
  });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 2);
  const parties = f.sqlite.prepare(
    "SELECT name, party_type, opening_balance_paise, opening_balance_dir FROM parties WHERE name IN ('Debtor Row','Creditor Row') ORDER BY name"
  ).all();
  assert.deepEqual(parties.map(row => [row.party_type, row.opening_balance_paise, row.opening_balance_dir]), [
    ['supplier', 5000, 'cr'],
    ['customer', 10000, 'dr'],
  ]);
  const debtorCode = f.sqlite.prepare("SELECT code FROM parties WHERE name='Debtor Row'").get().code;
  const creditorCode = f.sqlite.prepare("SELECT code FROM parties WHERE name='Creditor Row'").get().code;
  const debtorLines = f.sqlite.prepare(
    "SELECT vl.account_code, vl.debit_paise, vl.credit_paise FROM voucher_lines vl JOIN vouchers v ON v.id=vl.voucher_id WHERE v.ref=? ORDER BY vl.account_code"
  ).all(`OB-${debtorCode}`);
  const creditorLines = f.sqlite.prepare(
    "SELECT vl.account_code, vl.debit_paise, vl.credit_paise FROM voucher_lines vl JOIN vouchers v ON v.id=vl.voucher_id WHERE v.ref=? ORDER BY vl.account_code"
  ).all(`OB-${creditorCode}`);
  assert.deepEqual(debtorLines.map(row => [row.account_code, row.debit_paise, row.credit_paise]), [
    ['1100', 10000, 0], ['3200', 0, 10000],
  ]);
  assert.deepEqual(creditorLines.map(row => [row.account_code, row.debit_paise, row.credit_paise]), [
    ['2000', 0, 5000], ['3200', 5000, 0],
  ]);
});

test('party import reads an XLS workbook through the same validator and ledger route', async t => {
  const f = fixture(t);
  const sheet = XLSX.utils.aoa_to_sheet([
    ['code', 'name', 'party_type'],
    ['XLS1', 'Workbook Customer', 'customer'],
  ]);
  const bytes = XLSX.write({ SheetNames: ['Parties'], Sheets: { Parties: sheet } }, { type: 'buffer', bookType: 'xls' });
  const res = await f.call('/parties/import', { method: 'POST', bytes, contentType: 'application/vnd.ms-excel' });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.created, 1);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM parties WHERE code='XLS1'").get().n, 1);
});

// --- stock import -----------------------------------------------------------

test('stock import adds lots for valid rows and reports bad ones', async t => {
  const f = fixture(t);
  // seed a clean good so quantities are not offset by the catalog seed
  f.sqlite.prepare("INSERT INTO products (id,name,price,stock,category,kind) VALUES ('wid','Widget',1000,0,'misc','good')").run();
  const csv = [
    'product_id,qty,cost_paise',
    'wid,10,5000',
    'nope,5,100',       // unknown item
    'wid,0,100',        // bad qty
  ].join('\n');
  const res = await f.call('/stock/import', { method: 'POST', csv });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.equal(body.added, 1);
  assert.equal(body.errors.length, 2);
  const stock = f.sqlite.prepare("SELECT COALESCE(SUM(qty_remaining),0) q, COALESCE(SUM(cost_remaining_paise),0) v FROM stock_lots WHERE product_id='wid'").get();
  assert.equal(stock.q, 10);
  assert.equal(stock.v, 5000);
  // Dr Stock / Cr 3100 posted and balances
  assert.equal(f.sqlite.prepare("SELECT COALESCE(SUM(debit_paise),0) d FROM voucher_lines WHERE account_code='1200'").get().d, 5000);
  const net = f.sqlite.prepare('SELECT COALESCE(SUM(debit_paise),0)-COALESCE(SUM(credit_paise),0) d FROM voucher_lines').get().d;
  assert.equal(net, 0);
});

test('stock import rejects a service row', async t => {
  const f = fixture(t);
  f.sqlite.prepare("INSERT INTO products (id,name,price,stock,category,kind) VALUES ('svc','Svc',0,0,'svc','service')").run();
  const res = await f.call('/stock/import', { method: 'POST', csv: 'product_id,qty,cost_paise\nsvc,1,100' });
  const body = await res.json();
  assert.equal(body.added, 0);
  assert.equal(res.status, 400, 'all rows failed');
  assert.match(body.errors[0].error, /service/);
});

test('stock reconciliation accepts the provided item sheet layout and previews purchase-price valuation', async t => {
  const f = fixture(t);
  f.sqlite.prepare("INSERT INTO products (id,name,price,stock,category,kind) VALUES ('a101','Item 1',500,0,'general','good')").run();
  f.sqlite.prepare("INSERT INTO products (id,name,price,stock,category,kind,code) VALUES ('internal-item-code','Code Item',500,0,'general','good','1001')").run();
  f.sqlite.prepare("INSERT INTO products (id,name,price,stock,category,kind) VALUES ('uncoded-product-id','Uncoded Product',500,0,'general','good')").run();
  const seeded = await f.call('/stock-adjustments', { method: 'POST', body: {
    product_id: 'a101', direction: 'in', qty: 5, cost_paise: 2000,
    reason: 'found', client_ref: 'reconcile-layout-seed', txn_date: '2026-04-10',
  } });
  assert.equal(seeded.status, 201, await seeded.text());

  const sheet = XLSX.utils.aoa_to_sheet([
    ['Product ID', 'Item Code', 'Item Name', 'HSN', 'Sale Price', 'Purchase Price', 'Discount Type', 'Sale Discount', 'Opening Stock Quantity', 'Minimum Stock Quantity', 'Item Location', 'Tax Rate', 'Tax Inclusive'],
    ['', 'a101', 'Item 1', 'H001', '5', '4', 'Discount Amount', '1', '20', '5', 'Store 1', 'IGST@0%', 'N'],
    ['', '1001', 'Code Item', '', '5', '2', '', '', '3', '', '', '0%', 'N'],
    ['', '', 'Uncoded Product', '', '5', '3', '', '', '4', '', '', '', ''],
  ]);
  const bytes = XLSX.write({ SheetNames: ['Sheet0'], Sheets: { Sheet0: sheet } }, { type: 'buffer', bookType: 'xls' });
  const headers = { 'X-Batch-Ref': 'demo-sheet-reconcile' };
  const preview = await f.call('/stock-adjustments/reconcile?preview=1', {
    method: 'POST', bytes, contentType: 'application/vnd.ms-excel', headers,
  });
  const plan = await preview.json();
  assert.equal(preview.status, 200, JSON.stringify(plan));
  assert.equal(plan.proposed_items[0].actual_qty, 20);
  assert.equal(plan.proposed_items[0].qty, 15);
  assert.equal(plan.proposed_items[0].cost_paise, 6000);
  assert.equal(plan.proposed_items[1].cost_paise, 600);
  assert.equal(plan.proposed_items[1].product_id, 'internal-item-code');
  assert.equal(plan.proposed_items[2].product_id, 'uncoded-product-id');
  assert.equal(f.sqlite.prepare("SELECT SUM(qty_remaining) q FROM stock_lots WHERE product_id='a101'").get().q, 5,
    'the preview does not change stock');

  const applied = await f.call('/stock-adjustments/reconcile', {
    method: 'POST', bytes, contentType: 'application/vnd.ms-excel', headers,
  });
  const result = await applied.json();
  assert.equal(applied.status, 200, JSON.stringify(result));
  assert.equal(result.adjusted, 3);
  const stock = f.sqlite.prepare("SELECT SUM(qty_remaining) q, SUM(cost_remaining_paise) v FROM stock_lots WHERE product_id='a101'").get();
  assert.deepEqual(Object.values(stock), [20, 8000]);
  const codeStock = f.sqlite.prepare("SELECT SUM(qty_remaining) q, SUM(cost_remaining_paise) v FROM stock_lots WHERE product_id='internal-item-code'").get();
  assert.deepEqual(Object.values(codeStock), [3, 600]);
  const nameStock = f.sqlite.prepare("SELECT SUM(qty_remaining) q, SUM(cost_remaining_paise) v FROM stock_lots WHERE product_id='uncoded-product-id'").get();
  assert.deepEqual(Object.values(nameStock), [4, 1200]);
});

test('an all-bad party import returns 400', async t => {
  const f = fixture(t);
  const res = await f.call('/parties/import', { method: 'POST', csv: 'name,party_type\n,supplier' });
  assert.equal(res.status, 400);
});

test('party import rejects a header-only sheet instead of reporting a successful zero-row import', async t => {
  const f = fixture(t);
  const res = await f.call('/parties/import', {
    method: 'POST', csv: 'Name*,Dr/Cr,Contact No.,Email ID,Address,Opening Balance,Opening Date (dd/MM/yyyy),Shipping Address',
  });
  const body = await res.json();
  assert.equal(res.status, 400);
  assert.match(body.error, /at least one party row/);
});

test('an empty CSV body is a 400', async t => {
  const f = fixture(t);
  const res = await f.call('/parties/import', { method: 'POST', csv: '   ' });
  assert.equal(res.status, 400);
});
