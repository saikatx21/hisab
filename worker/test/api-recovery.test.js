/** HTTP handlers against real SQLite and the reviewed 0001–0005 schema, no server. */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
const migrations = [
  '0001_initial.sql',
  '0002_foundation.sql',
  '0003_items_images.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0019_parties.sql', '0020_party_transactions.sql', '0021_party_invoices.sql',
  '0022_stock_adjustments.sql',
  '0023_party_groups.sql',
  '0025_core_catalog_company_scope.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0040_locations.sql',
  '0041_bank_accounts.sql',
  '0049_import_template_fields.sql',
  '0050_quantity_milliunits.sql',
  '0051_stock_adjustment_quantity_milli.sql',
  '0052_item_party_attribution.sql',
  '0070_purchase_idempotency.sql',
  '0071_sale_document_details.sql',
  '0072_sale_eway_bill_number.sql',
  '0073_sale_line_display_and_discount.sql',
  '0054_sale_payment_bank_account.sql',
  '0057_cheque_accounts.sql', '0058_cheque_instruments.sql',
  '0109_company_unit_library.sql',
  '0110_bank_reconciliation_adjustments.sql',
  '0111_cash_bank_opening_balances.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  sqlite.exec(`CREATE TABLE stock_transfers (id INTEGER PRIMARY KEY AUTOINCREMENT, company_id TEXT NOT NULL,
    product_id TEXT NOT NULL, from_location_id TEXT NOT NULL, to_location_id TEXT NOT NULL,
    qty INTEGER NOT NULL, cost_paise INTEGER NOT NULL, txn_date TEXT NOT NULL,
    narration TEXT NOT NULL DEFAULT '', client_ref TEXT NOT NULL);`);
  t.after(() => sqlite.close());
  const queries = [];
  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { queries.push(sql); return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { queries.push(sql); return sqlite.prepare(sql).get(...params) ?? null; },
      async run() { queries.push(sql); return sqlite.prepare(sql).run(...params); },
    };
  }
  const DB = {
    prepare: sql => statement(sql),
    async batch(statements) {
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const stmt of statements) results.push(await stmt.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) {
        sqlite.exec('ROLLBACK');
        throw error;
      }
    },
  };
  const env = {
    DB, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN,
    IMAGES: {
      async get(key) {
        if (key !== 'items/espresso') return null;
        return {
          body: new Uint8Array([137, 80, 78, 71]), httpEtag: '"fixture"',
          writeHttpMetadata(headers) { headers.set('Content-Type', 'image/png'); },
        };
      },
    },
  };
  const call = (path, { token = TOKEN, method = 'GET', body, headers = {} } = {}) => {
    const requestHeaders = new Headers(headers);
    if (token !== null) requestHeaders.set('Authorization', `Bearer ${token}`);
    if (body !== undefined) requestHeaders.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers: requestHeaders,
      body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, queries, call };
}

test('legacy till and admin catalog requests need neither JWT configuration nor user tables', async t => {
  const f = fixture(t);
  for (const token of [TOKEN, ADMIN]) {
    const response = await f.call('/products', { token });
    assert.equal(response.status, 200);
    assert.ok((await response.json()).length >= 8);
  }
  const shop = await f.call('/shop');
  assert.equal(shop.status, 200);
  assert.equal((await shop.json()).gst_registration, 'regular');
  assert.ok(!f.queries.some(sql => /\b(users|roles|api_keys|sessions)\b/.test(sql)));
});

test('malformed and unsupported credentials fail closed as JSON, not thrown errors', async t => {
  const f = fixture(t);
  for (const token of [null, '', 'wrong', 'a.b.c', 'eyJhbGciOiJIUzI1NiJ9.invalid.signature']) {
    const response = await f.call('/products', { token, headers: { 'X-API-Key': 'pos_unprovisioned' } });
    assert.equal(response.status, 401);
    assert.equal(response.headers.get('Content-Type'), 'application/json');
    assert.equal(response.headers.get('Access-Control-Allow-Origin'), '*');
    assert.deepEqual(await response.json(), { error: 'unauthorized' });
  }
  assert.deepEqual(f.queries, []);
});

test('till credentials cannot reach books, settings, purchases, refunds or inventory writes', async t => {
  const f = fixture(t);
  const routes = [
    ['GET', '/sales'], ['GET', '/settings'], ['PUT', '/settings'],
    ['GET', '/reports/stock'], ['GET', '/reports/trial-balance'],
    ['POST', '/reports/sale-profit-preview'],
    ['GET', '/reports/profit-loss'], ['GET', '/reports/sales-register'], ['GET', '/reports/bill-wise-profit'],
    ['GET', '/reports/gst-rate-summary'],
    ['GET', '/reports/sales-trend'],
    ['GET', '/reports/gstr1'], ['POST', '/purchases'], ['POST', '/credit-notes'],
    ['POST', '/debit-notes'],
    ['POST', '/items'], ['PATCH', '/items/espresso'], ['DELETE', '/items/espresso'],
    ['POST', '/items/espresso/image'], ['POST', '/items/espresso/opening-stock'],
  ];
  for (const [method, path] of routes) {
    const response = await f.call(path, { method });
    assert.equal(response.status, 401, `${method} ${path}`);
    assert.deepEqual(await response.json(), { error: 'unauthorized' });
  }
  assert.deepEqual(f.queries, [], 'denied requests must not access the database');
});

test('sale profit preview is company-scoped, admin-only, read-only and FIFO-priced', async t => {
  const f = fixture(t);
  const denied = await f.call('/reports/sale-profit-preview', {
    token: TOKEN, method: 'POST', body: { lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 1000 }] },
  });
  assert.equal(denied.status, 401);

  const disabled = await f.call('/reports/sale-profit-preview', {
    token: ADMIN, method: 'POST', body: { lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 1000 }] },
  });
  assert.equal(disabled.status, 409);
  const enabled = await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: { show_profit_while_selling: true },
  });
  assert.equal(enabled.status, 200, await enabled.text());

  f.sqlite.prepare(`INSERT INTO products (id, name, price, stock, category, company_id, kind, is_active)
    SELECT 'remote-espresso', name, price, stock, category, 'other-company', kind, is_active
      FROM products WHERE id = 'espresso' AND company_id = 'default'`).run();
  const foreign = await f.call('/reports/sale-profit-preview', {
    token: ADMIN, method: 'POST', body: { lines: [{ product_id: 'remote-espresso', qty: 1, taxable_paise: 1000 }] },
  });
  assert.equal(foreign.status, 404);

  const stockBefore = f.sqlite.prepare(`SELECT SUM(qty_remaining_milli) AS qty_milli,
    SUM(cost_remaining_paise) AS cost_paise FROM stock_lots WHERE company_id = 'default' AND product_id = 'espresso'`).get();
  const vouchersBefore = f.sqlite.prepare(`SELECT COUNT(*) AS count FROM vouchers WHERE company_id = 'default'`).get().count;
  const response = await f.call('/reports/sale-profit-preview', {
    token: ADMIN, method: 'POST', body: { lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 1000 }] },
  });
  assert.equal(response.status, 200, await response.clone().text());
  const preview = await response.json();
  assert.equal(preview.goods_revenue_paise, 1000);
  assert.ok(Number.isSafeInteger(preview.fifo_cost_paise) && preview.fifo_cost_paise >= 0);
  assert.equal(preview.estimated_goods_gross_profit_paise, 1000 - preview.fifo_cost_paise);
  assert.equal(preview.excluded_service_lines, 0);
  assert.equal(preview.estimate_only, true);
  assert.deepEqual(f.sqlite.prepare(`SELECT SUM(qty_remaining_milli) AS qty_milli,
    SUM(cost_remaining_paise) AS cost_paise FROM stock_lots WHERE company_id = 'default' AND product_id = 'espresso'`).get(), stockBefore);
  assert.equal(f.sqlite.prepare(`SELECT COUNT(*) AS count FROM vouchers WHERE company_id = 'default'`).get().count, vouchersBefore);

  const malformed = await f.call('/reports/sale-profit-preview', {
    token: ADMIN, method: 'POST', body: { lines: [{ product_id: 'espresso', qty: -1, taxable_paise: 1000 }] },
  });
  assert.equal(malformed.status, 400);
});

test('till can create and reprint a sale by reference without sales-history access', async t => {
  const f = fixture(t);
  const client_ref = crypto.randomUUID();
  const created = await f.call('/sales', {
    method: 'POST', body: { client_ref, total: 250, items: [{ id: 'espresso', qty: 1 }] },
  });
  assert.equal(created.status, 201);
  const bill = await f.call(`/sales/${client_ref}`);
  assert.equal(bill.status, 200);
  const recorded = (await bill.json()).sale;
  assert.equal(recorded.client_ref, client_ref);
  assert.equal(recorded.lines.length, 1);
  assert.equal(recorded.lines[0].qty, 1);
  const counters = f.sqlite.prepare(`SELECT qty_returnable, taxable_returnable_paise,
    cgst_returnable_paise, sgst_returnable_paise, igst_returnable_paise
    FROM sale_lines WHERE sale_ref = ?`).get(client_ref);
  assert.equal(counters.qty_returnable, 1);
  assert.equal(counters.taxable_returnable_paise, recorded.taxable_paise);
  assert.equal(counters.cgst_returnable_paise, recorded.cgst_paise);
  assert.equal(counters.sgst_returnable_paise, recorded.sgst_paise);
  assert.equal(counters.igst_returnable_paise, recorded.igst_paise);
  const journal = f.sqlite.prepare(`SELECT vl.account_code, vl.debit_paise, vl.credit_paise
    FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
    WHERE v.type = 'sale' AND v.ref = ? ORDER BY vl.account_code`).all(client_ref);
  assert.deepEqual(journal.map(row => [row.account_code, row.debit_paise, row.credit_paise]), [
    ['1000', 300, 0], ['2100', 0, 19], ['2110', 0, 19], ['4000', 0, 212], ['5900', 0, 50],
  ]);
  assert.equal((await f.call('/sales')).status, 401);
});

test('UPI sale snapshots its linked company bank account and appears once in the bank register', async t => {
  const f = fixture(t);
  const bankId = 'bank_default_upi';
  f.sqlite.prepare(`INSERT INTO bank_accounts (id, company_id, account_name)
    VALUES (?, 'default', 'UPI Settlements')`).run(bankId);
  f.sqlite.prepare(`INSERT INTO bank_accounts (id, company_id, account_name)
    VALUES ('bank_other_upi', 'other-company', 'Other Tenant')`).run();
  const crossTenantLink = await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: { upi_bank_account_id: 'bank_other_upi' },
  });
  assert.equal(crossTenantLink.status, 400, 'a mapping cannot point into another company');
  const linked = await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: { upi_bank_account_id: ` ${bankId} ` },
  });
  assert.equal(linked.status, 200, await linked.text());

  const client_ref = crypto.randomUUID();
  const sale = await f.call('/sales', {
    method: 'POST', body: {
      client_ref, total: 250, payment_mode: 'upi', items: [{ id: 'espresso', qty: 1 }],
    },
  });
  assert.equal(sale.status, 201, await sale.text());
  const saved = f.sqlite.prepare(`SELECT payment_mode, amount_paise, bank_account_id
    FROM sale_payments WHERE sale_ref = ?`).get(client_ref);
  assert.equal(saved.payment_mode, 'upi');
  assert.equal(saved.amount_paise, 300);
  assert.equal(saved.bank_account_id, bankId);
  assert.equal(f.sqlite.prepare(`SELECT COUNT(*) AS n FROM vouchers WHERE type = 'sale' AND ref = ?`)
    .get(client_ref).n, 1, 'the sale posts one balanced voucher');
  assert.equal(f.sqlite.prepare(`SELECT COUNT(*) AS n FROM vouchers WHERE type = 'bank_transaction' AND ref = ?`)
    .get(client_ref).n, 0, 'bank attribution must not post a second deposit voucher');
  const totals = f.sqlite.prepare(`SELECT COALESCE(SUM(debit_paise), 0) AS debits,
    COALESCE(SUM(credit_paise), 0) AS credits FROM voucher_lines`).get();
  assert.equal(totals.debits, totals.credits, 'all ledger postings remain balanced');

  const transactions = await f.call(`/bank-accounts/${bankId}/transactions`, { token: ADMIN });
  const rows = await transactions.json();
  assert.equal(transactions.status, 200);
  assert.equal(rows.length, 1);
  assert.equal(rows[0].payment_mode, 'upi');
  assert.equal(rows[0].source, 'sale');
  const otherTenantTransactions = await f.call('/bank-accounts/bank_other_upi/transactions', { token: ADMIN });
  assert.equal(otherTenantTransactions.status, 404);

  const report = await f.call('/reports/bank-register?from=2026-04-01&to=2027-03-31', { token: ADMIN });
  const reportBody = await report.json();
  assert.equal(report.status, 200, JSON.stringify(reportBody));
  assert.equal(reportBody.accounts.find(account => account.bank_account_id === bankId).net_movement_paise, 300);
});

test('image query credential is restricted to the public till token and image routes', async t => {
  const f = fixture(t);
  const image = await f.call(`/images/items/espresso?t=${TOKEN}`, { token: null });
  assert.equal(image.status, 200);
  assert.equal(image.headers.get('Content-Type'), 'image/png');
  assert.equal((await f.call(`/images/items/espresso?t=${ADMIN}`, { token: null })).status, 401);
  assert.equal((await f.call('/images/items/espresso', { token: ADMIN })).status, 200);
  assert.equal((await f.call(`/products?t=${TOKEN}`, { token: null })).status, 401);
  assert.equal((await f.call(`/settings?t=${TOKEN}`, { token: null })).status, 401);
  for (const bad of ['\n', '\u0000', 'अमान्य', 'wrong-token', `${TOKEN}\n`, `${TOKEN} `]) {
    const response = await f.call(`/images/items/espresso?t=${encodeURIComponent(bad)}`, { token: null });
    assert.equal(response.status, 401);
    assert.deepEqual(await response.json(), { error: 'unauthorized' });
  }
});

test('catalog remains available without optional image storage and image routes return 503', async t => {
  const f = fixture(t);
  delete f.env.IMAGES;

  const catalog = await f.call('/items');
  assert.equal(catalog.status, 200);
  assert.ok((await catalog.json()).length > 0);

  const upload = await f.call('/items/espresso/image', {
    method: 'POST', token: ADMIN, body: {},
  });
  assert.equal(upload.status, 503);
  assert.deepEqual(await upload.json(), { error: 'image storage not configured' });

  const image = await f.call('/images/items/espresso');
  assert.equal(image.status, 503);
  assert.deepEqual(await image.json(), { error: 'image storage not configured' });

  const denied = await f.call('/images/items/espresso', { token: null });
  assert.equal(denied.status, 401, 'missing image storage must not bypass auth');
});

test('item edit detail loads saved master fields without expanding the catalog response', async t => {
  const f = fixture(t);
  f.sqlite.prepare('UPDATE products SET purchase_price_paise = ? WHERE id = ?').run(7350, 'espresso');
  const catalog = await (await f.call('/items')).json();
  assert.equal(catalog.some(item => Object.hasOwn(item, 'discount_type')), false);
  assert.equal(catalog.find(item => item.id === 'espresso').purchase_price_paise, 7350);
  const response = await f.call('/items/espresso', { token: ADMIN });
  assert.equal(response.status, 200);
  const item = await response.json();
  assert.equal(item.id, 'espresso');
  assert.ok(Object.hasOwn(item, 'purchase_price_paise'));
  assert.ok(Object.hasOwn(item, 'discount_type'));
  assert.equal((await f.call('/items/not-an-item', { token: ADMIN })).status, 404);
});

test('recent item sale prices return at most five tenant-owned invoice lines', async t => {
  const f = fixture(t);
  for (let index = 1; index <= 6; index += 1) {
    const sale = await f.call('/sales', {
      method: 'POST', body: {
        client_ref: `recent-item-price-${index}`, total: 4000,
        items: [{ id: 'delivery', qty: 1 }],
      },
    });
    assert.equal(sale.status, 201);
  }
  const response = await f.call('/items/delivery/recent-sales', { token: ADMIN });
  assert.equal(response.status, 200);
  const result = await response.json();
  assert.equal(result.item_id, 'delivery');
  assert.equal(result.recent_sales.length, 5);
  assert.equal(result.recent_sales[0].price_paise, 4000);
  assert.equal(result.recent_sales[0].qty, 1);
  f.env.COMPANY_ID = 'another-company';
  const isolated = await f.call('/items/delivery/recent-sales', { token: ADMIN });
  assert.equal(isolated.status, 404);
});

test('path matching precedes authorization and decoding follows authorization', async t => {
  const f = fixture(t);
  assert.equal((await f.call('/sales/missing-reference')).status, 404);
  assert.equal((await f.call('/sales/%', { token: null })).status, 401);
  assert.equal((await f.call('/sales/%')).status, 400);
  assert.equal((await f.call('/items/%', { method: 'PATCH' })).status, 401);
  assert.equal((await f.call('/items/%', { method: 'PATCH', token: ADMIN })).status, 400);
  assert.equal((await f.call('/unknown/path')).status, 404);
  assert.equal((await f.call('/unknown/path', { token: null })).status, 401);
});

test('unfinished identity and API-key routes are not activated in the legacy API', async t => {
  const f = fixture(t);
  // The Phase 5 login/session foundation activated /auth/login, /auth/register
  // and /auth/me (real, tested routes with their own schema in migration 0018).
  // F34 (migration 0046) later activated a REAL /audit-log on its own schema —
  // see security-http.test.js — so it is deliberately not in this still-dead
  // list. The remaining DRAFT routes below are still not wired; they must stay
  // 404 and must not touch the database.
  for (const [method, path] of [
    ['GET', '/users'], ['GET', '/users/1'], ['POST', '/api-keys'],
  ]) {
    assert.equal((await f.call(path, { method, token: ADMIN })).status, 404, `${method} ${path}`);
  }
  assert.deepEqual(f.queries, []);
});

test('CORS preflight includes PATCH for the existing item-edit API', async t => {
  const f = fixture(t);
  const response = await f.call('/items/espresso', { method: 'OPTIONS', token: null });
  assert.equal(response.status, 200);
  assert.ok(response.headers.get('Access-Control-Allow-Methods').split(/,\s*/).includes('PATCH'));
  assert.deepEqual(f.queries, []);
});

test('legacy settings update succeeds without activating the draft audit schema', async t => {
  const f = fixture(t);
  const response = await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: {
      price_mode: 'exclusive', round_off_enabled: false,
      display_purchase_price: false, barcode_scanning_enabled: false, print_time_on_invoices: false,
      bill_footer_enabled: false, bill_footer: 'Keep this invoice for your records',
      cash_sale_default: false, invoice_preview_enabled: true,
      print_party_name_on_invoices: true, add_time_on_transactions: true,
      show_last_five_sale_prices: true, share_transaction_as: 'text',
      payment_terms_enabled: true, customer_po_details_enabled: true,
      additional_details_enabled: true, transportation_details_enabled: true,
      eway_bill_number_enabled: true, print_place_of_supply_enabled: false,
      transaction_discount_enabled: true,
      credit_note_series: 'CRN',
    },
  });
  assert.equal(response.status, 200);
  const settings = await response.json();
  assert.equal(settings.price_mode, 'exclusive');
  assert.equal(settings.round_off_enabled, '0');
  assert.equal(settings.credit_note_series, 'CRN');
  assert.equal(settings.display_purchase_price, '0');
  assert.equal(settings.barcode_scanning_enabled, '0');
  assert.equal(settings.print_time_on_invoices, '0');
  const shop = await (await f.call('/shop', { token: ADMIN })).json();
  assert.equal(shop.display_purchase_price, false);
  assert.equal(shop.barcode_scanning_enabled, false);
  assert.equal(shop.print_time_on_invoices, false);
  assert.equal(shop.bill_footer_enabled, false);
  assert.equal(shop.bill_footer, 'Keep this invoice for your records');
  assert.equal(shop.cash_sale_default, false);
  assert.equal(shop.invoice_preview_enabled, true);
  assert.equal(shop.print_party_name_on_invoices, true);
  assert.equal(shop.add_time_on_transactions, true);
  assert.equal(shop.show_last_five_sale_prices, true);
  assert.equal(shop.share_transaction_as, 'text');
  assert.equal(shop.payment_terms_enabled, true);
  assert.equal(shop.customer_po_details_enabled, true);
  assert.equal(shop.additional_details_enabled, true);
  assert.equal(shop.transportation_details_enabled, true);
  assert.equal(shop.eway_bill_number_enabled, true);
  assert.equal(shop.print_place_of_supply_enabled, false);
  assert.equal(shop.transaction_discount_enabled, true);
  assert.equal((await f.call('/settings', { token: ADMIN })).status, 200);
  assert.equal(shop.count_label, 'Pcs/Pack');
  const countLabel = await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: { count_label: 'Box' },
  });
  assert.equal(countLabel.status, 200);
  assert.equal((await countLabel.json()).count_label, 'Box');
  assert.equal((await (await f.call('/shop', { token: ADMIN })).json()).count_label, 'Box');
  const invalidCountLabel = await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: { count_label: ' '.repeat(31) },
  });
  assert.equal(invalidCountLabel.status, 400);
  const invalid = await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: { barcode_scanning_enabled: 'disabled' },
  });
  assert.equal(invalid.status, 400);
  const invalidFooter = await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: { bill_footer: 'x'.repeat(501) },
  });
  assert.equal(invalidFooter.status, 400);
  const invalidShareFormat = await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: { share_transaction_as: 'pdf' },
  });
  assert.equal(invalidShareFormat.status, 400);
  assert.ok(!f.queries.some(sql => /\baudit_log\b/.test(sql)));
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM sqlite_master WHERE name = 'audit_log'").get().n, 0);
});

test('transaction display settings remain isolated between companies', async t => {
  const f = fixture(t);
  f.env.COMPANY_ID = 'shop-a';
  assert.equal((await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: {
      display_purchase_price: false, count_label: 'Box', transaction_discount_enabled: true,
      show_profit_while_selling: true, link_payments_to_invoices_enabled: false,
      credit_note_series: 'CRN', state_code: '7',
    },
  })).status, 200);
  const a = await (await f.call('/shop', { token: ADMIN })).json();
  assert.equal(a.display_purchase_price, false);
  assert.equal(a.count_label, 'Box');
  assert.equal(a.transaction_discount_enabled, true);
  assert.equal(a.show_profit_while_selling, true);
  assert.equal(a.link_payments_to_invoices_enabled, false);
  assert.equal(a.state_code, '07');
  assert.equal((await (await f.call('/settings', { token: ADMIN })).json()).credit_note_series, 'CRN');
  f.env.COMPANY_ID = 'shop-b';
  const b = await (await f.call('/shop', { token: ADMIN })).json();
  assert.equal(b.display_purchase_price, true);
  assert.equal(b.count_label, 'Pcs/Pack');
  assert.equal(b.transaction_discount_enabled, false);
  assert.equal(b.show_profit_while_selling, false);
  assert.equal(b.link_payments_to_invoices_enabled, true);
  assert.equal(b.state_code, '19');
  assert.equal((await (await f.call('/settings', { token: ADMIN })).json()).credit_note_series, 'CN');
  assert.equal(b.cash_sale_default, true);
  assert.equal(b.invoice_preview_enabled, false);
});

test('sale document details survive posting and are returned with the printed bill', async t => {
  const f = fixture(t);
  assert.equal((await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: {
      customer_po_details_enabled: true,
      additional_details_enabled: true,
      transportation_details_enabled: true,
      eway_bill_number_enabled: true,
      print_place_of_supply_enabled: false,
    },
  })).status, 200);
  const response = await f.call('/sales', {
    method: 'POST', body: {
      client_ref: 'sale-document-details-1', total: 4000,
      items: [{ id: 'delivery', qty: 1 }],
      document_details: {
        customer_po_number: 'PO-2026-18',
        additional_details: 'Deliver before noon',
        transportation_details: 'Van 12 · LR-44',
        eway_bill_number: 'EWB-123456789012',
      },
    },
  });
  assert.equal(response.status, 201);
  const sale = await (await f.call('/admin/sales/sale-document-details-1', { token: ADMIN })).json();
  assert.equal(sale.sale.document_details.customer_po_number, 'PO-2026-18');
  assert.equal(sale.sale.document_details.additional_details, 'Deliver before noon');
  assert.equal(sale.sale.document_details.transportation_details, 'Van 12 · LR-44');
  assert.equal(sale.sale.document_details.eway_bill_number, 'EWB-123456789012');
  const bill = await f.call('/sales/sale-document-details-1?format=a4');
  assert.equal(bill.status, 200);
  const html = await bill.text();
  assert.ok(html.includes('PO-2026-18'));
  assert.ok(html.includes('Deliver before noon'));
  assert.ok(html.includes('Van 12'));
  assert.ok(html.includes('E-way bill no.: EWB-123456789012'));
  assert.ok(!html.includes('Place of supply: 19'));
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers WHERE ref = ?')
    .get('sale-document-details-1').n, 1);
});

test('invoice discounts change taxable value and display-only Count never changes stock qty', async t => {
  const f = fixture(t);
  const response = await f.call('/sales', {
    method: 'POST', body: {
      client_ref: 'sale-line-display-1', total: 3400,
      invoice_discount_paise: 500,
      items: [{ id: 'delivery', qty: 1, display_count: '4', count_label: 'Boxes' }],
    },
  });
  assert.equal(response.status, 201);
  const row = f.sqlite.prepare(`SELECT qty, taxable_paise, discount_paise,
    display_count, count_label FROM sale_lines WHERE sale_ref = ?`)
    .get('sale-line-display-1');
  assert.equal(row.qty, 1);
  assert.equal(row.taxable_paise, 2890);
  assert.equal(row.discount_paise, 500);
  assert.equal(row.display_count, '4');
  assert.equal(row.count_label, 'Boxes');
  const details = await (await f.call('/sales/sale-line-display-1')).json();
  assert.equal(details.sale.lines[0].display_count, '4');
  const bill = await f.call('/sales/sale-line-display-1?format=a4');
  const html = await bill.text();
  assert.ok(html.includes('4 Boxes'));
  assert.ok(html.includes('Discount:'));
  assert.ok(html.includes('5.00'));
});

test('payment terms are snapshotted from a customer without changing the sale total', async t => {
  const f = fixture(t);
  await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: { payment_terms_enabled: true },
  });
  const partyResponse = await f.call('/parties', {
    token: ADMIN, method: 'POST', body: {
      code: 'TERMS-1', name: 'Terms Buyer', party_type: 'customer', credit_days: 14,
    },
  });
  assert.equal(partyResponse.status, 201);
  const party = await partyResponse.json();
  const beforeVouchers = f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n;
  const saleResponse = await f.call('/sales', {
    method: 'POST', body: {
      client_ref: 'payment-terms-sale-1', total: 4000, payment_mode: 'credit',
      party_id: party.id, business_date: '2026-12-01',
      items: [{ id: 'delivery', qty: 1 }],
    },
  });
  assert.equal(saleResponse.status, 201);
  const details = f.sqlite.prepare(
    'SELECT payment_terms_days, due_date FROM sale_document_details WHERE company_id = ? AND sale_ref = ?'
  ).get('default', 'payment-terms-sale-1');
  assert.equal(details.payment_terms_days, 14);
  assert.equal(details.due_date, '2026-12-15');
  assert.equal(f.sqlite.prepare('SELECT total_paise FROM sales WHERE client_ref = ?')
    .get('payment-terms-sale-1').total_paise, 4000);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, beforeVouchers + 1);
});

const reports = [
  'stock', 'trial-balance', 'profit-loss', 'balance-sheet', 'sales-register', 'bill-wise-profit', 'gst-rate-summary',
  'purchase-register', 'item-activity', 'stock-transfers', 'cash-book', 'day-book', 'integrity/stock',
];

test('all report HTTP adapters return JSON Responses with omitted date defaults', async t => {
  const f = fixture(t);
  for (const name of reports) {
    const response = await f.call(`/reports/${name}`, { token: ADMIN });
    assert.ok(response instanceof Response, name);
    assert.equal(response.status, 200, name);
    assert.equal(response.headers.get('Content-Type'), 'application/json', name);
    assert.equal(response.headers.get('Access-Control-Allow-Origin'), '*', name);
    assert.ok(await response.json(), name);
  }
});

test('invalid report dates produce controlled HTTP 400 responses', async t => {
  const f = fixture(t);
  for (const name of reports) {
    const key = ['stock', 'balance-sheet', 'integrity/stock'].includes(name) ? 'as_of' : 'from';
    for (const value of ['bad-date', '2026-02-30', '']) {
      const response = await f.call(`/reports/${name}?${key}=${value}`, { token: ADMIN });
      assert.equal(response.status, 400, `${name} ${key}=${value}`);
      assert.equal(typeof (await response.json()).error, 'string');
    }
  }
});

test('stock HTTP response retains the existing qty/value and totalValuePaise contract', async t => {
  const f = fixture(t);
  const response = await f.call('/reports/stock', { token: ADMIN });
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.items.find(item => item.id === 'espresso').qty, 100);
  assert.ok(body.items.every(item => Number.isInteger(item.qty) && Number.isInteger(item.value_paise)));
  assert.equal(body.totalValuePaise, body.items.reduce((sum, item) => sum + item.value_paise, 0));
  assert.deepEqual(body.categories, [
    { category: 'bakery', item_count: 2, qty: 75, value_paise: 0 },
    { category: 'drinks', item_count: 4, qty: 480, value_paise: 0 },
    { category: 'food', item_count: 2, qty: 45, value_paise: 0 },
  ]);
  f.sqlite.prepare("UPDATE products SET minimum_stock_qty = 101 WHERE id = 'espresso'").run();
  const lowStockResponse = await f.call('/reports/stock?filter=low_stock', { token: ADMIN });
  assert.equal(lowStockResponse.status, 200);
  const lowStock = await lowStockResponse.json();
  assert.deepEqual(lowStock.items.map(item => item.id), ['espresso']);
  assert.equal(lowStock.items[0].low_stock, true);
  assert.equal(lowStock.totals.qty, lowStock.items[0].qty);
  assert.equal(body.reconciliation.reconciled, true);
});

test('report queries remain bound to the supplied per-shop database', async t => {
  const a = fixture(t);
  const b = fixture(t);
  const client_ref = crypto.randomUUID();
  assert.equal((await a.call('/sales', {
    method: 'POST', body: { client_ref, total: 4000, items: [{ id: 'delivery', qty: 1 }] },
  })).status, 201);
  assert.equal((await a.call('/purchases', {
    token: ADMIN, method: 'POST', body: {
      supplier_name: 'Shop A supplier', supplier_inv_no: 'A-ONLY',
      lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 100 }],
    },
  })).status, 201);
  const partyId = a.sqlite.prepare(
    'INSERT INTO parties (company_id, code, name, party_type) VALUES (?, ?, ?, ?)'
  ).run('default', 'A-PARTY', 'Shop A Customer', 'customer').lastInsertRowid;
  a.sqlite.prepare('UPDATE sales SET party_id = ? WHERE client_ref = ?').run(partyId, client_ref);
  const own = await (await a.call('/reports/sales-register', { token: ADMIN })).json();
  const other = await (await b.call('/reports/sales-register', { token: ADMIN })).json();
  const ownSale = own.documents.find(row => row.document_ref === client_ref);
  assert.equal(ownSale.party_id, partyId);
  assert.equal(ownSale.party_name, 'Shop A Customer');
  assert.ok(!other.documents.some(row => row.document_ref === client_ref));
  for (const [name, value] of [
    ['stock', body => body.totalValuePaise],
    ['trial-balance', body => body.totalDebit],
    ['profit-loss', body => body.revenue.total_paise],
    ['balance-sheet', body => body.totals.assets_paise],
    ['purchase-register', body => body.count],
    ['bill-wise-profit', body => body.totals.unavailable_document_count],
    ['gst-rate-summary', body => body.totals.taxable_paise],
    ['item-activity', body => body.totals.net_sales_paise],
    ['cash-book', body => body.entries.length],
    ['day-book', body => body.count],
    ['integrity/stock', body => body.fifo_stock_paise],
  ]) {
    const owned = await (await a.call(`/reports/${name}`, { token: ADMIN })).json();
    const isolated = await (await b.call(`/reports/${name}`, { token: ADMIN })).json();
    assert.ok(value(owned) > 0, `${name} must expose Shop A's own activity`);
    assert.equal(value(isolated), 0, `${name} must not expose Shop A's activity in Shop B`);
  }
});

test('catalogue and sale lookup are isolated by the server company boundary', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`
    INSERT INTO products (id, company_id, name, price, purchase_price_paise, stock, category, kind)
    VALUES ('shop-a-only', 'shop-a', 'Shop A only', 100, 150, 0, 'test', 'good')
  `).run();
  f.sqlite.prepare(`
    INSERT INTO products (id, company_id, name, price, purchase_price_paise, stock, category, kind)
    VALUES ('shop-b-only', 'shop-b', 'Shop B only', 100, 300, 0, 'test', 'good')
  `).run();

  f.env.COMPANY_ID = 'shop-a';
  const aItems = await (await f.call('/items', { token: ADMIN })).json();
  assert.ok(aItems.some(item => item.id === 'shop-a-only'));
  assert.equal(aItems.find(item => item.id === 'shop-a-only').purchase_price_paise, 150);
  assert.ok(!aItems.some(item => item.id === 'shop-b-only'));

  f.env.COMPANY_ID = 'shop-b';
  const bItems = await (await f.call('/items', { token: ADMIN })).json();
  assert.ok(bItems.some(item => item.id === 'shop-b-only'));
  assert.equal(bItems.find(item => item.id === 'shop-b-only').purchase_price_paise, 300);
  assert.ok(!bItems.some(item => item.id === 'shop-a-only'));

  const sale = await f.call('/sales', {
    method: 'POST',
    body: { client_ref: 'cross-company-catalog-1', total: 100, items: [{ id: 'shop-a-only', qty: 1 }] },
  });
  assert.equal(sale.status, 400);
  assert.match((await sale.json()).error, /unknown|inactive/i);
});

test('sales, vouchers and invoice numbering stay inside the server company scope', async t => {
  const f = fixture(t);
  for (const companyId of ['shop-a', 'shop-b']) {
    f.sqlite.prepare(`
      INSERT INTO products
        (id, company_id, name, price, stock, category, kind, tax_code, gst_rate_bps, unit)
      VALUES (?, ?, ?, 100, 0, 'test', 'service', '996813', 0, 'NA')
    `).run(`${companyId}-service`, companyId, `${companyId} service`);
  }

  f.env.COMPANY_ID = 'shop-a';
  assert.equal((await f.call('/sales', {
    method: 'POST', body: {
      client_ref: 'company-sale-a-1', total: 100,
      items: [{ id: 'shop-a-service', qty: 1 }],
    },
  })).status, 201);

  f.env.COMPANY_ID = 'shop-b';
  assert.equal((await f.call('/sales', {
    method: 'POST', body: {
      client_ref: 'company-sale-b-1', total: 100,
      items: [{ id: 'shop-b-service', qty: 1 }],
    },
  })).status, 201);

  const soldAt = f.sqlite.prepare('SELECT sold_at FROM sales WHERE client_ref = ?')
    .get('company-sale-a-1').sold_at;
  const day = new Date(`${soldAt.replace(' ', 'T')}Z`);
  day.setUTCMinutes(day.getUTCMinutes() + 330);
  const businessDate = day.toISOString().slice(0, 10);
  f.env.COMPANY_ID = 'shop-a';
  const shopATrend = await (await f.call(
    `/reports/sales-trend?from=${businessDate}&to=${businessDate}`, { token: ADMIN },
  )).json();
  f.env.COMPANY_ID = 'shop-b';
  const shopBTrend = await (await f.call(
    `/reports/sales-trend?from=${businessDate}&to=${businessDate}`, { token: ADMIN },
  )).json();
  assert.equal(shopATrend.document_count, 1);
  assert.equal(shopBTrend.document_count, 1);
  assert.equal(shopATrend.total_paise, shopBTrend.total_paise);

  const a = await (await f.call('/sales', { token: ADMIN })).json();
  assert.deepEqual(a.sales.map(row => row.client_ref), ['company-sale-b-1']);
  const aBooks = await (await f.call('/reports/trial-balance', { token: ADMIN })).json();
  assert.ok(aBooks.totalDebit > 0);

  f.env.COMPANY_ID = 'shop-a';
  const b = await (await f.call('/sales', { token: ADMIN })).json();
  assert.deepEqual(b.sales.map(row => row.client_ref), ['company-sale-a-1']);
  const bBooks = await (await f.call('/reports/trial-balance', { token: ADMIN })).json();
  assert.ok(bBooks.totalDebit > 0);

  const numbers = f.sqlite.prepare(
    'SELECT company_id, invoice_no FROM sales ORDER BY company_id'
  ).all();
  assert.equal(numbers[0].company_id, 'shop-a');
  assert.equal(numbers[1].company_id, 'shop-b');
  assert.equal(numbers[0].invoice_no, numbers[1].invoice_no);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers WHERE company_id = ?').get('shop-a').n, 1);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers WHERE company_id = ?').get('shop-b').n, 1);
});
