import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const ADMIN = 'order-admin-token';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql', '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql', '0019_parties.sql',
  '0025_core_catalog_company_scope.sql', '0026_core_financial_company_scope.sql',
  '0046_security.sql', '0053_company_purge_immutable_guard.sql', '0064_business_orders.sql',
  '0074_sales_document_kinds.sql', '0080_business_order_numbering.sql',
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
        for (let index = 0; index < statements.length; index += 1) {
          try { results.push(await statements[index].run()); }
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

function seedParty(sqlite, companyId, code, type) {
  const result = sqlite.prepare(
    'INSERT INTO parties (company_id, code, name, party_type) VALUES (?, ?, ?, ?)'
  ).run(companyId, code, `${type} ${code}`, type);
  return Number(result.lastInsertRowid);
}

function seedItem(sqlite, companyId, id, name) {
  sqlite.prepare(`INSERT INTO products
    (id, name, price, stock, category, kind, unit, is_active, company_id)
    VALUES (?, ?, 100, 10, 'general', 'good', 'PCS', 1, ?)`)
    .run(id, name, companyId);
}

const saleOrder = (partyId, clientRef = 'order-1') => ({
  order_type: 'sale', order_date: '2026-12-07', delivery_date: '2026-12-10',
  party_id: partyId, client_ref: clientRef,
  lines: [{ product_id: 'item-a', quantity: '1.333', unit_price_paise: 101 }],
});

test('orders are idempotent, reportable, tenant-scoped and never post stock or ledger movements', async t => {
  const f = fixture(t);
  const partyId = seedParty(f.sqlite, 'company-a', 'C-1', 'customer');
  seedItem(f.sqlite, 'company-a', 'item-a', 'Spanner');
  const stockBefore = f.sqlite.prepare('SELECT stock FROM products WHERE id = ?').get('item-a').stock;
  const vouchersBefore = f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n;

  const created = await f.call('/orders', { method: 'POST', body: saleOrder(partyId) });
  assert.equal(created.status, 201);
  const result = await created.json();
  assert.equal(result.status, 'open');
  assert.equal(result.subtotal_paise, 135);
  assert.equal(result.document_no, 'SO/26-27/0001');
  assert.throws(() => f.sqlite.prepare('UPDATE business_orders SET subtotal_paise = 999 WHERE id = ?').run(result.id), /only open-order cancellation is allowed/);
  assert.throws(() => f.sqlite.prepare('UPDATE business_order_lines SET quantity_milli = 2000 WHERE order_id = ?').run(result.id), /business order lines are immutable/);
  assert.throws(() => f.sqlite.prepare('DELETE FROM business_order_events WHERE order_id = ?').run(result.id), /business order events are append-only/);

  const duplicate = await f.call('/orders', { method: 'POST', body: saleOrder(partyId) });
  assert.equal(duplicate.status, 200);
  const duplicateResult = await duplicate.json();
  assert.equal(duplicateResult.duplicate, true);
  assert.equal(duplicateResult.document_no, result.document_no);
  const conflict = await f.call('/orders', {
    method: 'POST', body: {
      ...saleOrder(partyId), lines: [{ product_id: 'item-a', quantity: '2', unit_price_paise: 101 }],
    },
  });
  assert.equal(conflict.status, 409);

  const report = await f.call('/reports/order-transactions?type=sale&status=open');
  assert.equal(report.status, 200);
  const orderPage = await report.json();
  const orders = orderPage.orders;
  assert.equal(orders.length, 1);
  assert.equal(orderPage.has_more, false);
  assert.equal(orders[0].party_name, 'customer C-1');
  assert.equal(orders[0].subtotal_paise, 135);
  assert.equal(orders[0].document_no, result.document_no);

  const itemReport = await f.call('/reports/order-items');
  const itemPage = await itemReport.json();
  assert.equal(itemPage.has_more, false);
  assert.deepEqual(itemPage.items.map(row => [row.product_name, row.quantity, row.line_subtotal_paise]), [
    ['Spanner', 1.333, 135],
  ]);
  const second = await f.call('/orders', { method: 'POST', body: saleOrder(partyId, 'order-2') });
  assert.equal(second.status, 201);
  const firstPage = await (await f.call('/reports/order-transactions?type=sale&status=open&limit=1')).json();
  const secondPage = await (await f.call('/reports/order-transactions?type=sale&status=open&limit=1&offset=1')).json();
  assert.equal(firstPage.orders.length, 1);
  assert.equal(firstPage.has_more, true);
  assert.equal(secondPage.orders.length, 1);
  assert.equal(secondPage.has_more, false);
  const detail = await f.call(`/orders/${result.id}`);
  assert.equal(detail.status, 200);
  assert.equal((await detail.json()).events[0].event_type, 'created');

  const otherTenant = f.callAs('company-b');
  assert.equal((await otherTenant('/orders')).status, 200);
  assert.deepEqual(await (await otherTenant('/orders')).json(), []);
  assert.equal((await otherTenant(`/orders/${result.id}`)).status, 404);
  assert.deepEqual(await (await otherTenant('/reports/order-items')).json(), { items: [], has_more: false });
  assert.equal(f.sqlite.prepare('SELECT stock FROM products WHERE id = ?').get('item-a').stock, stockBefore);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, vouchersBefore);
});

test('estimates and proforma invoices are distinct non-posting sale documents', async t => {
  const f = fixture(t);
  const partyId = seedParty(f.sqlite, 'company-a', 'C-DOC', 'customer');
  seedItem(f.sqlite, 'company-a', 'item-a', 'Spanner');
  const vouchersBefore = f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n;
  const document = { ...saleOrder(partyId, 'estimate-1'), document_kind: 'estimate' };
  const response = await f.call('/orders', { method: 'POST', body: document });
  assert.equal(response.status, 201);
  const created = await response.json();
  assert.equal(created.document_no, 'EST/26-27/0001');
  assert.equal(f.sqlite.prepare('SELECT document_kind FROM business_orders WHERE id = ?').get(created.id).document_kind, 'estimate');
  assert.equal((await (await f.call(`/orders/${created.id}`)).json()).document_kind, 'estimate');
  const page = await (await f.call('/reports/order-transactions?type=sale')).json();
  assert.equal(page.orders[0].document_kind, 'estimate');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, vouchersBefore);

  const proforma = await f.call('/orders', { method: 'POST', body: {
    ...saleOrder(partyId, 'proforma-1'), document_kind: 'proforma_invoice',
  } });
  assert.equal(proforma.status, 201);
  assert.equal((await proforma.json()).document_no, 'PI/26-27/0001');
  const wrongType = await f.call('/orders', { method: 'POST', body: {
    ...saleOrder(partyId, 'purchase-estimate'), order_type: 'purchase', document_kind: 'estimate',
  } });
  assert.equal(wrongType.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, vouchersBefore);
});

test('order, estimate, and proforma prefixes are company settings with independent FY counters', async t => {
  const f = fixture(t);
  const customerId = seedParty(f.sqlite, 'company-a', 'C-SERIES', 'customer');
  const supplierId = seedParty(f.sqlite, 'company-a', 'S-SERIES', 'supplier');
  seedItem(f.sqlite, 'company-a', 'item-a', 'Bolt');
  const settings = await f.call('/settings', { method: 'PUT', body: {
    sale_order_series: 'SOX', purchase_order_series: 'POX', estimate_series: 'QTE', proforma_invoice_series: 'PFX',
  } });
  assert.equal(settings.status, 200);

  const sale = await f.call('/orders', { method: 'POST', body: saleOrder(customerId, 'series-sale') });
  assert.equal((await sale.json()).document_no, 'SOX/26-27/0001');
  const purchase = await f.call('/orders', { method: 'POST', body: {
    ...saleOrder(supplierId, 'series-purchase'), order_type: 'purchase',
  } });
  assert.equal((await purchase.json()).document_no, 'POX/26-27/0001');
  const estimate = await f.call('/orders', { method: 'POST', body: {
    ...saleOrder(customerId, 'series-estimate'), document_kind: 'estimate',
  } });
  assert.equal((await estimate.json()).document_no, 'QTE/26-27/0001');
  const proforma = await f.call('/orders', { method: 'POST', body: {
    ...saleOrder(customerId, 'series-proforma'), document_kind: 'proforma_invoice',
  } });
  assert.equal((await proforma.json()).document_no, 'PFX/26-27/0001');
  const report = await f.call('/reports/order-transactions');
  assert.deepEqual((await report.json()).orders.map(row => row.document_no).sort(), [
    'PFX/26-27/0001', 'POX/26-27/0001', 'QTE/26-27/0001', 'SOX/26-27/0001',
  ]);
  const otherTenant = f.callAs('company-b');
  const tenantSettings = await otherTenant('/settings');
  assert.equal((await tenantSettings.json()).sale_order_series, 'SO');
});

test('orders require an active company-matched party and goods item; cancellation is audited', async t => {
  const f = fixture(t);
  const partyId = seedParty(f.sqlite, 'company-a', 'C-2', 'customer');
  const supplierId = seedParty(f.sqlite, 'company-a', 'S-2', 'supplier');
  seedItem(f.sqlite, 'company-a', 'item-a', 'Spanner');
  seedParty(f.sqlite, 'company-b', 'C-B', 'customer');

  const wrongType = await f.call('/orders', { method: 'POST', body: saleOrder(supplierId, 'wrong-type') });
  assert.equal(wrongType.status, 404);
  const wrongCompany = await f.call('/orders', { method: 'POST', body: saleOrder(3, 'wrong-company') });
  assert.equal(wrongCompany.status, 404);
  const inactive = await f.call('/orders', { method: 'POST', body: {
    ...saleOrder(partyId, 'inactive-item'), lines: [{ product_id: 'missing', quantity: '1', unit_price_paise: 100 }],
  } });
  assert.equal(inactive.status, 404);

  const created = await f.call('/orders', { method: 'POST', body: saleOrder(partyId, 'cancel-me') });
  const id = (await created.json()).id;
  const cancelled = await f.call(`/orders/${id}/cancel`, { method: 'POST', body: { reason: 'Customer requested' } });
  assert.equal(cancelled.status, 200);
  assert.equal((await cancelled.json()).status, 'cancelled');
  const repeated = await f.call(`/orders/${id}/cancel`, { method: 'POST', body: {} });
  assert.equal((await repeated.json()).duplicate, true);
  const detail = await f.call(`/orders/${id}`);
  assert.deepEqual((await detail.json()).events.map(event => event.event_type).sort(), ['cancelled', 'created']);
  const audit = f.sqlite.prepare('SELECT action FROM audit_log WHERE entity_id = ? ORDER BY id').all(id);
  assert.deepEqual(audit.map(row => row.action), ['order.create', 'order.cancel']);
});

test('order API validates filters, rejects till access and preserves purchase type', async t => {
  const f = fixture(t);
  const supplierId = seedParty(f.sqlite, 'company-a', 'S-1', 'supplier');
  seedItem(f.sqlite, 'company-a', 'item-a', 'Bolt');
  const response = await f.call('/orders', { method: 'POST', body: {
    order_type: 'purchase', order_date: '2026-12-07', party_id: supplierId,
    client_ref: 'purchase-1', lines: [{ product_id: 'item-a', quantity: '2', unit_price_paise: 300 }],
  } });
  assert.equal(response.status, 201);
  const list = await f.call('/orders?type=purchase');
  assert.equal((await list.json())[0].order_type, 'purchase');
  assert.equal((await f.call('/reports/order-items?from=2026-02-30')).status, 400);
  assert.equal((await f.call('/orders?status=unknown')).status, 400);
  assert.equal((await f.call('/orders', { token: 'till-token' })).status, 401);
});
