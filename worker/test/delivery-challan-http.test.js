import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const ADMIN = 'delivery-admin-token';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql', '0018_auth_users_sessions.sql', '0019_parties.sql',
  '0020_party_transactions.sql', '0025_core_catalog_company_scope.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql', '0040_locations.sql', '0045_stock_transfers.sql',
  '0046_security.sql', '0049_import_template_fields.sql', '0050_quantity_milliunits.sql',
  '0053_company_purge_immutable_guard.sql',
  '0064_business_orders.sql', '0074_sales_document_kinds.sql',
  '0075_manual_journal_entries.sql', '0076_delivery_challans.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, companyId = 'company-a') {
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
        for (const [index, statementItem] of statements.entries()) {
          try { results.push(await statementItem.run()); }
          catch (error) { throw new Error(`batch statement ${index}: ${error.message}`, { cause: error }); }
        }
        sqlite.exec('COMMIT');
        return results;
      } catch (error) { sqlite.exec('ROLLBACK'); throw error; }
    },
  };
  const callAs = tenant => (path, { method = 'GET', body, token = ADMIN } = {}) => worker.fetch(
    new Request(`https://worker.test${path}`, {
      method,
      headers: { Authorization: `Bearer ${token}`, ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
      body: body === undefined ? undefined : JSON.stringify(body),
    }),
    { DB, COMPANY_ID: tenant, POS_ADMIN_TOKEN: ADMIN },
  );
  return { sqlite, call: callAs(companyId), callAs };
}

function seed(f, { stockMilli = 5000, companyId = 'company-a' } = {}) {
  f.sqlite.prepare(`INSERT INTO parties (company_id, code, name, party_type) VALUES (?, 'C-1', 'Customer One', 'customer')`)
    .run(companyId);
  f.sqlite.prepare(`INSERT INTO locations (id, company_id, name) VALUES ('main-a', ?, 'Main')`).run(companyId);
  f.sqlite.prepare(`INSERT INTO products
    (id, company_id, name, price, stock, kind, unit, tax_code, is_active, default_location_id)
    VALUES ('item-a', ?, 'Tea', 1000, 0, 'good', 'KG', '0902', 1, 'main-a')`).run(companyId);
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, qty_in_milli, qty_remaining_milli,
     cost_in_paise, cost_remaining_paise, company_id, location_id)
    VALUES ('item-a', 5, 5, ?, ?, 10000, 10000, ?, 'main-a')`)
    .run(stockMilli, stockMilli, companyId);
}

function draft(clientRef = 'dc-1', qty = '1.250') {
  return {
    client_ref: clientRef,
    party_id: 1,
    issue_date: '2026-12-14',
    purpose: 'Goods sent for approval',
    narration: 'Dispatch to customer',
    lines: [{ product_id: 'item-a', qty: String(qty), from_location_id: 'main-a' }],
  };
}

test('Delivery Challan moves fractional FIFO stock to transit without posting sale, GST, or COGS', async t => {
  const f = fixture(t);
  seed(f);
  const before = f.sqlite.prepare('SELECT SUM(cost_remaining_paise) AS value FROM stock_lots').get().value;
  const response = await f.call('/delivery-challans', { method: 'POST', body: draft() });
  const body = await response.json();
  assert.equal(response.status, 201, JSON.stringify(body));
  assert.equal(body.challan_number, 'DC/26-27/000001');
  assert.equal(body.fifo_cost_paise, 2500);
  const after = f.sqlite.prepare('SELECT SUM(cost_remaining_paise) AS value FROM stock_lots').get().value;
  assert.equal(after, before);
  const moved = f.sqlite.prepare(`SELECT l.location_role, SUM(s.qty_remaining_milli) AS qty_milli
    FROM stock_lots s JOIN locations l ON l.id = s.location_id
    WHERE s.product_id = 'item-a' GROUP BY l.location_role ORDER BY l.location_role`).all();
  assert.deepEqual(moved.map(row => [row.location_role, row.qty_milli]), [['delivery_transit', 1250], ['stock', 3750]]);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM sales').get().count, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM vouchers').get().count, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM delivery_challan_lines').get().count, 1);
  const detail = await f.call(`/delivery-challans/${body.id}`);
  assert.equal((await detail.json()).lines[0].quantity, 1.25);
});

test('Delivery Challan uses the configured company prefix and preserves its FY sequence on retry', async t => {
  const f = fixture(t);
  seed(f);
  const saved = await f.call('/settings', { method: 'PUT', body: { delivery_challan_series: 'OUT' } });
  assert.equal(saved.status, 200);
  const body = draft('dc-prefixed');
  const created = await f.call('/delivery-challans', { method: 'POST', body });
  assert.equal(created.status, 201);
  const first = await created.json();
  assert.equal(first.challan_number, 'OUT/26-27/000001');
  const retry = await f.call('/delivery-challans', { method: 'POST', body });
  assert.equal(retry.status, 200);
  assert.equal((await retry.json()).challan_number, first.challan_number);
  const otherTenant = f.callAs('company-b');
  assert.equal((await (await otherTenant('/settings')).json()).delivery_challan_series, 'DC');
});

test('Delivery Challan retries are idempotent and changed payloads conflict', async t => {
  const f = fixture(t);
  seed(f);
  const body = draft();
  const first = await f.call('/delivery-challans', { method: 'POST', body });
  assert.equal(first.status, 201);
  const retry = await f.call('/delivery-challans', { method: 'POST', body });
  assert.equal(retry.status, 200);
  assert.equal((await retry.json()).duplicate, true);
  const changed = await f.call('/delivery-challans', { method: 'POST', body: draft('dc-1', '1.5') });
  assert.equal(changed.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM delivery_challans').get().count, 1);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS count FROM stock_lots WHERE product_id = 'item-a' AND location_id != ?").get('main-a').count, 1);
});

test('Delivery Challan enforces stock, company, permission and locked-year boundaries', async t => {
  const f = fixture(t);
  seed(f);
  assert.equal((await f.call('/delivery-challans', { method: 'POST', body: draft('oversell', 99) })).status, 409);
  assert.equal((await f.call('/delivery-challans', { method: 'POST', token: 'till-token', body: draft('till') })).status, 401);
  assert.deepEqual(await (await f.callAs('company-b')('/delivery-challans')).json(), []);
  f.sqlite.prepare(`INSERT INTO financial_year_locks (company_id, fy, period_start, period_end)
    VALUES ('company-a', '26-27', '2026-04-01', '2027-03-31')`).run();
  assert.equal((await f.call('/delivery-challans', { method: 'POST', body: draft('locked') })).status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM delivery_challans').get().count, 0);
  assert.equal(f.sqlite.prepare("SELECT SUM(qty_remaining_milli) AS qty FROM stock_lots WHERE product_id = 'item-a'").get().qty, 5000);
});

test('Delivery Challan refuses services, inactive items, invalid quantities and invalid lines', async t => {
  const f = fixture(t);
  seed(f);
  const invalidQuantity = await f.call('/delivery-challans', { method: 'POST', body: draft('bad-qty', '1.0001') });
  assert.equal(invalidQuantity.status, 400);
  f.sqlite.prepare("UPDATE products SET kind = 'service' WHERE id = 'item-a'").run();
  assert.equal((await f.call('/delivery-challans', { method: 'POST', body: draft('service') })).status, 400);
  f.sqlite.prepare("UPDATE products SET kind = 'good', is_active = 0 WHERE id = 'item-a'").run();
  assert.equal((await f.call('/delivery-challans', { method: 'POST', body: draft('inactive') })).status, 404);
});
