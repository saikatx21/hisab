import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const TOKEN = 'admin-token-x';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql', '0004_refunds.sql', '0005_actor_identity.sql',
  '0007_sale_payments.sql', '0008_supplier_returns.sql', '0009_service_rate_cards.sql',
  '0010_projects_timesheets.sql', '0011_service_posting_foundation.sql',
  '0012_service_billing_gating.sql', '0013_service_invoices.sql',
  '0014_service_receipts.sql', '0015_tds_receipts_26as.sql', '0016_service_wip.sql',
  '0017_service_over_time.sql', '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql', '0019_parties.sql', '0020_party_transactions.sql',
  '0021_party_invoices.sql', '0022_stock_adjustments.sql', '0046_security.sql',
  '0050_quantity_milliunits.sql',
  '0051_stock_adjustment_quantity_milli.sql', '0040_locations.sql',
  '0053_company_purge_immutable_guard.sql',
  '0064_business_orders.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0052_item_party_attribution.sql', '0070_purchase_idempotency.sql',
  '0073_sale_line_display_and_discount.sql', '0088_sale_line_free_quantity.sql',
  '0098_company_scoped_voucher_ref.sql',
  '0102_goods_receipt_notes.sql', '0103_grn_invoice_matching.sql',
  '0104_grn_po_receipt_guard.sql', '0105_grn_unlinked_po_priority_guard.sql',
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
      if (beforeBatch) {
        const hook = beforeBatch;
        beforeBatch = null;
        await hook();
      }
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const s of statements) results.push(await s.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) { sqlite.exec('ROLLBACK'); throw error; }
    },
  };
  const env = { DB, COMPANY_ID: 'default', POS_ADMIN_TOKEN: TOKEN };
  const call = (path, body, token = TOKEN) => worker.fetch(new Request(`https://worker.test${path}`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  }), env);
  const get = (path, token = TOKEN) => worker.fetch(new Request(`https://worker.test${path}`, {
    method: 'GET', headers: { Authorization: `Bearer ${token}` },
  }), env);
  const sessionToken = (role = 'admin') => {
    const nextId = sqlite.prepare('SELECT COUNT(*) n FROM auth_users').get().n + 1;
    const token = nextId.toString(16).padStart(64, '0');
    const user = sqlite.prepare(`INSERT INTO auth_users
      (company_id, username, password_hash, role, display_name)
      VALUES ('default', ?, 'unused-test-hash', ?, 'Test User')`)
      .run(`grn-user-${nextId}`, role);
    sqlite.prepare(`INSERT INTO auth_sessions (token_hash, user_id, company_id, expires_at)
      VALUES (?, ?, 'default', '2999-01-01T00:00:00Z')`)
      .run(createHash('sha256').update(token).digest('hex'), Number(user.lastInsertRowid));
    return token;
  };
  let beforeBatch;
  return { sqlite, call, get, sessionAdminToken: () => sessionToken('admin'), sessionToken,
    setBeforeBatch(hook) { beforeBatch = hook; } };
}

test('GRN posts the PO cost, adds the linked FIFO lot, and is idempotent', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products (id, name, price, stock, category, kind)
    VALUES ('grn-widget', 'Widget', 1000, 0, 'misc', 'good')`).run();
  f.sqlite.prepare(`INSERT INTO parties (company_id, code, name, party_type)
    VALUES ('default', 'SUP-1', 'Supplier', 'supplier')`).run();
  const partyId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP-1'").get().id;
  f.sqlite.prepare(`INSERT INTO business_orders
    (id, company_id, order_type, party_id, order_date, status, subtotal_paise, client_ref, request_fingerprint)
    VALUES ('po-1', 'default', 'purchase', ?, '2026-12-20', 'open', 800, 'po-ref', 'po-fp')`).run(partyId);
  f.sqlite.prepare(`INSERT INTO business_order_lines
    (company_id, order_id, line_no, product_id, product_name, unit, quantity_milli, unit_price_paise, line_subtotal_paise)
    VALUES ('default', 'po-1', 1, 'grn-widget', 'Widget', 'pcs', 2000, 400, 800)`).run();

  const body = {
    client_ref: 'grn-1', business_date: '2026-12-24', supplier_name: 'Supplier', party_id: partyId,
    lines: [{ product_id: 'grn-widget', qty_milli: 2000, purchase_order_id: 'po-1', purchase_order_line_no: 1 }],
  };
  const receiverToken = f.sessionAdminToken();
  const legacyReceipt = await f.call('/grns', body);
  assert.equal(legacyReceipt.status, 403, 'shared admin credential cannot provide receiver identity');
  const missingSupplier = await f.call('/grns', { ...body, client_ref: 'grn-missing-party', party_id: null }, receiverToken);
  assert.equal(missingSupplier.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM goods_receipts').get().n, 0);
  const response = await f.call('/grns', body, receiverToken);
  const created = await response.json();
  assert.equal(response.status, 201, JSON.stringify(created));
  assert.equal(created.total_cost_paise, 800);
  const savedLine = f.sqlite.prepare(`SELECT sl.id AS stock_lot_id, sl.qty_remaining_milli, sl.cost_remaining_paise,
      gl.unit_cost_paise, gl.cost_paise,
      gl.cost_source, gl.cost_status, gl.source_document_ref, gl.estimated,
      gl.owner_approved, gl.allow_pending_sale
    FROM goods_receipt_lines gl JOIN stock_lots sl ON sl.company_id = gl.company_id AND sl.grn_line_id = gl.id
    WHERE gl.goods_receipt_id = ? AND gl.line_no = 1`).get(created.grn_id);
  assert.deepEqual(created.lots, [{
    line_no: 1,
    product_id: 'grn-widget',
    unit_cost_paise: savedLine.unit_cost_paise,
    cost_paise: savedLine.cost_paise,
    cost_source: savedLine.cost_source,
    cost_pending: savedLine.cost_status === 'cost_pending',
    source_document_ref: savedLine.source_document_ref,
    estimated: savedLine.estimated === 1,
    owner_approved: savedLine.owner_approved === 1,
    allow_pending_sale: savedLine.allow_pending_sale === 1,
    stock_lot_id: savedLine.stock_lot_id,
    remaining_quantity_milli: savedLine.qty_remaining_milli,
    remaining_cost_paise: savedLine.cost_remaining_paise,
  }]);
  assert.ok(Number.isSafeInteger(created.lots[0].stock_lot_id) && created.lots[0].stock_lot_id > 0);
  const availableResponse = await f.get(`/purchases/received-lines?party_id=${partyId}`, receiverToken);
  const available = await availableResponse.json();
  assert.equal(availableResponse.status, 200, JSON.stringify(available));
  assert.deepEqual(available.lines.map(({ grn_line_id, product_id, available_quantity_milli }) => ({
    grn_line_id, product_id, available_quantity_milli,
  })), [{ grn_line_id: 1, product_id: 'grn-widget', available_quantity_milli: 2000 }]);
  assert.equal(f.sqlite.prepare("SELECT total_cost_paise FROM goods_receipts WHERE client_ref = 'grn-1'").get().total_cost_paise, 800);
  const lot = f.sqlite.prepare("SELECT qty_remaining_milli, cost_remaining_paise, grn_line_id FROM stock_lots WHERE product_id = 'grn-widget'").get();
  assert.equal(lot.qty_remaining_milli, 2000);
  assert.equal(lot.cost_remaining_paise, 800);
  assert.equal(lot.grn_line_id, 1);
  const voucher = f.sqlite.prepare(`SELECT SUM(vl.debit_paise) d, SUM(vl.credit_paise) c
    FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
    WHERE v.type = 'grn_accrual'`).get();
  assert.equal(voucher.d, 800);
  assert.equal(voucher.c, 800);
  const retry = await f.call('/grns', body, receiverToken);
  const retried = await retry.json();
  assert.equal(retry.status, 200, JSON.stringify(retried));
  assert.equal(retried.duplicate, true);
  assert.deepEqual(retried.lots, created.lots, 'idempotent retry returns the original Worker FIFO lot mapping');
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM goods_receipts WHERE client_ref = 'grn-1'").get().n, 1);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM stock_lots WHERE product_id = 'grn-widget'").get().n, 1);
});

test('GRN cannot bypass an open priced PO by omitting its line reference', async t => {
  const f = fixture(t);
  f.sqlite.prepare("INSERT INTO products (id, name, price, stock, category, kind) VALUES ('po-priority-item', 'Item', 1000, 0, 'misc', 'good')").run();
  f.sqlite.prepare("INSERT INTO parties (company_id, code, name, party_type) VALUES ('default', 'SUP-PRIORITY', 'Supplier', 'supplier')").run();
  const partyId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP-PRIORITY'").get().id;
  f.sqlite.prepare(`INSERT INTO business_orders
    (id, company_id, order_type, party_id, order_date, status, subtotal_paise, client_ref, request_fingerprint)
    VALUES ('po-priority', 'default', 'purchase', ?, '2026-12-20', 'open', 400, 'po-priority-ref', 'fp')`).run(partyId);
  f.sqlite.prepare(`INSERT INTO business_order_lines
    (company_id, order_id, line_no, product_id, product_name, unit, quantity_milli, unit_price_paise, line_subtotal_paise)
    VALUES ('default', 'po-priority', 1, 'po-priority-item', 'Item', 'pcs', 1000, 400, 400)`).run();
  const response = await f.call('/grns', {
    client_ref: 'grn-bypass', business_date: '2026-12-24', supplier_name: 'Supplier', party_id: partyId,
    lines: [{ product_id: 'po-priority-item', qty_milli: 1000,
      delivery_unit_cost_paise: 450, delivery_document_ref: 'challan-1',
      delivery_price_approved: true, owner_approval_reason: 'Approve price' }],
  }, f.sessionAdminToken());
  assert.equal(response.status, 409, await response.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM goods_receipts WHERE client_ref = 'grn-bypass'").get().n, 0);
});

test('GRN cannot bypass an open priced PO using an unverified supplier name', async t => {
  const f = fixture(t);
  f.sqlite.prepare("INSERT INTO products (id, name, price, stock, category, kind) VALUES ('po-name-item', 'Item', 1000, 0, 'misc', 'good')").run();
  f.sqlite.prepare("INSERT INTO parties (company_id, code, name, party_type) VALUES ('default', 'SUP-NAME', 'Named Supplier', 'supplier')").run();
  const partyId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP-NAME'").get().id;
  f.sqlite.prepare(`INSERT INTO business_orders
    (id, company_id, order_type, party_id, order_date, status, subtotal_paise, client_ref, request_fingerprint)
    VALUES ('po-name', 'default', 'purchase', ?, '2026-12-20', 'open', 400, 'po-name-ref', 'fp')`).run(partyId);
  f.sqlite.prepare(`INSERT INTO business_order_lines
    (company_id, order_id, line_no, product_id, product_name, unit, quantity_milli, unit_price_paise, line_subtotal_paise)
    VALUES ('default', 'po-name', 1, 'po-name-item', 'Item', 'pcs', 1000, 400, 400)`).run();
  const response = await f.call('/grns', {
    client_ref: 'grn-name-bypass', business_date: '2026-12-24', supplier_name: 'Supplier Alias', party_id: null,
    lines: [{ product_id: 'po-name-item', qty_milli: 1000,
      delivery_unit_cost_paise: 450, delivery_document_ref: 'challan-name',
      delivery_price_approved: true, owner_approval_reason: 'Approve price' }],
  }, f.sessionAdminToken());
  assert.equal(response.status, 409, await response.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM goods_receipts WHERE client_ref = 'grn-name-bypass'").get().n, 0);
});

test('database blocks an unlinked GRN when a priced PO appears before its write', async t => {
  const f = fixture(t);
  f.sqlite.prepare("INSERT INTO products (id, name, price, stock, category, kind) VALUES ('po-race-priority-item', 'Item', 1000, 0, 'misc', 'good')").run();
  f.sqlite.prepare("INSERT INTO parties (company_id, code, name, party_type) VALUES ('default', 'SUP-RACE-PRIORITY', 'Supplier', 'supplier')").run();
  const partyId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP-RACE-PRIORITY'").get().id;
  f.setBeforeBatch(() => {
    f.sqlite.prepare(`INSERT INTO business_orders
      (id, company_id, order_type, party_id, order_date, status, subtotal_paise, client_ref, request_fingerprint)
      VALUES ('po-race-priority', 'default', 'purchase', ?, '2026-12-24', 'open', 400, 'po-race-priority-ref', 'fp')`).run(partyId);
    f.sqlite.prepare(`INSERT INTO business_order_lines
      (company_id, order_id, line_no, product_id, product_name, unit, quantity_milli, unit_price_paise, line_subtotal_paise)
      VALUES ('default', 'po-race-priority', 1, 'po-race-priority-item', 'Item', 'pcs', 1000, 400, 400)`).run();
  });
  const response = await f.call('/grns', {
    client_ref: 'grn-race-priority', business_date: '2026-12-24', supplier_name: 'Supplier', party_id: partyId,
    lines: [{ product_id: 'po-race-priority-item', qty_milli: 1000,
      delivery_unit_cost_paise: 450, delivery_document_ref: 'challan-2',
      delivery_price_approved: true, owner_approval_reason: 'Approve price' }],
  }, f.sessionAdminToken());
  assert.equal(response.status, 409, await response.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM goods_receipts WHERE client_ref = 'grn-race-priority'").get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM stock_lots WHERE product_id = 'po-race-priority-item'").get().n, 0);
});

test('database blocks a free-text-supplier GRN when a PO appears before its write', async t => {
  const f = fixture(t);
  f.sqlite.prepare("INSERT INTO products (id, name, price, stock, category, kind) VALUES ('po-name-race-item', 'Item', 1000, 0, 'misc', 'good')").run();
  f.sqlite.prepare("INSERT INTO parties (company_id, code, name, party_type) VALUES ('default', 'SUP-NAME-RACE', 'Named Supplier', 'supplier')").run();
  const partyId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP-NAME-RACE'").get().id;
  f.setBeforeBatch(() => {
    f.sqlite.prepare(`INSERT INTO business_orders
      (id, company_id, order_type, party_id, order_date, status, subtotal_paise, client_ref, request_fingerprint)
      VALUES ('po-name-race', 'default', 'purchase', ?, '2026-12-24', 'open', 400, 'po-name-race-ref', 'fp')`).run(partyId);
    f.sqlite.prepare(`INSERT INTO business_order_lines
      (company_id, order_id, line_no, product_id, product_name, unit, quantity_milli, unit_price_paise, line_subtotal_paise)
      VALUES ('default', 'po-name-race', 1, 'po-name-race-item', 'Item', 'pcs', 1000, 400, 400)`).run();
  });
  const response = await f.call('/grns', {
    client_ref: 'grn-name-race', business_date: '2026-12-24', supplier_name: 'Supplier Alias', party_id: null,
    lines: [{ product_id: 'po-name-race-item', qty_milli: 1000,
      delivery_unit_cost_paise: 450, delivery_document_ref: 'challan-name-race',
      delivery_price_approved: true, owner_approval_reason: 'Approve price' }],
  }, f.sessionAdminToken());
  assert.equal(response.status, 409, await response.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM goods_receipts WHERE client_ref = 'grn-name-race'").get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM stock_lots WHERE product_id = 'po-name-race-item'").get().n, 0);
});

test('purchase invoice matching a GRN accruals only the variance and updates the same FIFO lot', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products (id, name, price, stock, category, kind)
    VALUES ('grn-invoice-widget', 'Widget', 1000, 0, 'misc', 'good')`).run();
  f.sqlite.prepare(`INSERT INTO parties (company_id, code, name, party_type)
    VALUES ('default', 'SUP-GRN', 'Supplier', 'supplier')`).run();
  const partyId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP-GRN'").get().id;
  f.sqlite.prepare(`INSERT INTO business_orders
    (id, company_id, order_type, party_id, order_date, status, subtotal_paise, client_ref, request_fingerprint)
    VALUES ('po-grn-invoice', 'default', 'purchase', ?, '2026-12-20', 'open', 800, 'po-grn-invoice-ref', 'fp')`).run(partyId);
  f.sqlite.prepare(`INSERT INTO business_order_lines
    (company_id, order_id, line_no, product_id, product_name, unit, quantity_milli, unit_price_paise, line_subtotal_paise)
    VALUES ('default', 'po-grn-invoice', 1, 'grn-invoice-widget', 'Widget', 'pcs', 2000, 400, 800)`).run();
  const receiverToken = f.sessionAdminToken();
  const receipt = await f.call('/grns', {
    client_ref: 'grn-invoice-source', business_date: '2026-12-24',
    supplier_name: 'Supplier', party_id: partyId,
    lines: [{ product_id: 'grn-invoice-widget', qty_milli: 2000,
      purchase_order_id: 'po-grn-invoice', purchase_order_line_no: 1 }],
  }, receiverToken);
  assert.equal(receipt.status, 201, JSON.stringify(await receipt.json()));
  const grnLineId = f.sqlite.prepare(`SELECT id FROM goods_receipt_lines
    WHERE product_id = 'grn-invoice-widget'`).get().id;
  const sale = await f.call('/sales', {
    client_ref: 'sale-before-grn-invoice', business_date: '2026-12-24',
    total: 10, payment_mode: 'cash', items: [{ id: 'grn-invoice-widget', qty: 1 }],
  });
  assert.equal(sale.status, 201, JSON.stringify(await sale.json()));

  const invoiceBody = {
    client_ref: 'purchase-grn-invoice', supplier_name: 'Supplier', supplier_inv_no: 'INV-GRN-1',
    business_date: '2026-12-24', party_id: partyId, payment_mode: 'credit',
    lines: [{ product_id: 'grn-invoice-widget', qty: 2, taxable_paise: 900,
      gst_rate_bps: 0, tax_paise: 0, grn_line_id: grnLineId,
      invoice_price_approved: true, invoice_price_approval_reason: 'Supplier invoice approved by owner' }],
  };
  const invoice = await f.call('/purchases', invoiceBody);
  assert.equal(invoice.status, 403, 'legacy shared admin credential cannot approve a PO price override');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM purchases').get().n, 0);
  const selfApproval = await f.call('/purchases', invoiceBody, receiverToken);
  assert.equal(selfApproval.status, 403, 'GRN receiver cannot approve their own price override');
  const approverToken = f.sessionAdminToken();
  const approvedInvoice = await f.call('/purchases', invoiceBody, approverToken);
  const invoiceResult = await approvedInvoice.json();
  assert.equal(approvedInvoice.status, 201, JSON.stringify(invoiceResult));
  const purchaseLineId = f.sqlite.prepare('SELECT id FROM purchase_lines WHERE grn_line_id = ?').get(grnLineId).id;
  assert.deepEqual(invoiceResult.grn_matches, [{
    purchase_line_id: purchaseLineId,
    grn_line_id: grnLineId,
    grn_client_ref: 'grn-invoice-source',
    grn_line_number: 1,
    product_id: 'grn-invoice-widget',
    matched_start_quantity_milli: 0,
    invoice_taxable_paise: 900,
    invoice_cgst_paise: 0,
    invoice_sgst_paise: 0,
    invoice_igst_paise: 0,
    matched_quantity_milli: 2_000,
    matched_on_hand_qty_milli: 1_000,
    provisional_cost_paise: 800,
    invoice_cost_paise: 900,
    inventory_variance_paise: 50,
    cogs_variance_paise: 50,
  }]);
  assert.equal(invoiceResult.voucher_lines.reduce((sum, line) => sum + line.debit_paise, 0), 900);
  assert.equal(invoiceResult.voucher_lines.reduce((sum, line) => sum + line.credit_paise, 0), 900);
  const retry = await f.call('/purchases', invoiceBody, approverToken);
  const retried = await retry.json();
  assert.equal(retry.status, 200, JSON.stringify(retried));
  assert.equal(retried.duplicate, true);
  assert.deepEqual(retried.grn_matches, invoiceResult.grn_matches);
  assert.deepEqual(retried.voucher_lines, invoiceResult.voucher_lines);
  assert.equal(invoiceResult.voucher_lines.reduce((sum, line) => sum + line.debit_paise, 0),
    invoiceResult.voucher_lines.reduce((sum, line) => sum + line.credit_paise, 0));
  const remainingResponse = await f.get(`/purchases/received-lines?party_id=${partyId}`, approverToken);
  const remaining = await remainingResponse.json();
  assert.equal(remainingResponse.status, 200, JSON.stringify(remaining));
  assert.deepEqual(remaining.lines, [], 'a fully invoice-matched GRN line is no longer available to purchase UI');
  const lot = f.sqlite.prepare(`SELECT qty_remaining_milli, cost_in_paise,
      cost_remaining_paise, purchase_line_id, grn_line_id
    FROM stock_lots WHERE grn_line_id = ?`).get(grnLineId);
  assert.equal(lot.qty_remaining_milli, 1000);
  assert.equal(lot.cost_in_paise, 900);
  assert.equal(lot.cost_remaining_paise, 450);
  assert.equal(lot.purchase_line_id, null);
  const match = f.sqlite.prepare(`SELECT invoice_price_approval_user_id, invoice_price_approval_reason,
      inventory_variance_paise, cogs_variance_paise
    FROM grn_invoice_matches WHERE grn_line_id = ?`).get(grnLineId);
  assert.equal(match.invoice_price_approval_user_id, 2);
  assert.equal(match.invoice_price_approval_reason, 'Supplier invoice approved by owner');
  assert.equal(match.inventory_variance_paise, 50);
  assert.equal(match.cogs_variance_paise, 50);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) n FROM stock_lots WHERE product_id = 'grn-invoice-widget'").get().n, 1);
  const totals = f.sqlite.prepare(`SELECT SUM(vl.debit_paise) d, SUM(vl.credit_paise) c
    FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
    WHERE v.type IN ('grn_accrual', 'purchase')`).get();
  assert.equal(totals.d, totals.c);
  assert.equal(totals.d, 1700, 'GRN 800 plus invoice cost variance 100 and clearing payable 800');
  assert.equal(f.sqlite.prepare("SELECT SUM(debit_paise) n FROM voucher_lines WHERE account_code = '5000'").get().n, 450,
    'one sale at provisional 400 plus the sold 50-paise invoice variance reaches COGS 450');
});

test('partial supplier invoices preserve each matched FIFO cost layer for later sales', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products (id, name, price, stock, category, kind)
    VALUES ('grn-layer-widget', 'Widget', 1000, 0, 'misc', 'good')`).run();
  f.sqlite.prepare(`INSERT INTO parties (company_id, code, name, party_type)
    VALUES ('default', 'SUP-LAYER', 'Supplier', 'supplier')`).run();
  const partyId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP-LAYER'").get().id;
  f.sqlite.prepare(`INSERT INTO business_orders
    (id, company_id, order_type, party_id, order_date, status, subtotal_paise, client_ref, request_fingerprint)
    VALUES ('po-grn-layer', 'default', 'purchase', ?, '2026-12-20', 'open', 800, 'po-grn-layer-ref', 'fp')`).run(partyId);
  f.sqlite.prepare(`INSERT INTO business_order_lines
    (company_id, order_id, line_no, product_id, product_name, unit, quantity_milli, unit_price_paise, line_subtotal_paise)
    VALUES ('default', 'po-grn-layer', 1, 'grn-layer-widget', 'Widget', 'pcs', 2000, 400, 800)`).run();
  const receiverToken = f.sessionAdminToken();
  const receipt = await f.call('/grns', {
    client_ref: 'grn-layer-source', business_date: '2026-12-24', supplier_name: 'Supplier', party_id: partyId,
    lines: [{ product_id: 'grn-layer-widget', qty_milli: 2000,
      purchase_order_id: 'po-grn-layer', purchase_order_line_no: 1 }],
  }, receiverToken);
  assert.equal(receipt.status, 201, JSON.stringify(await receipt.json()));
  const grnLineId = f.sqlite.prepare("SELECT id FROM goods_receipt_lines WHERE product_id = 'grn-layer-widget'").get().id;
  const sessionToken = f.sessionAdminToken();
  const invoice = async (ref, invoiceNo, taxable) => f.call('/purchases', {
    client_ref: ref, supplier_name: 'Supplier', supplier_inv_no: invoiceNo,
    business_date: '2026-12-24', party_id: partyId, payment_mode: 'credit',
    lines: [{ product_id: 'grn-layer-widget', qty: 1, taxable_paise: taxable,
      gst_rate_bps: 0, tax_paise: 0, grn_line_id: grnLineId,
      invoice_price_approved: true, invoice_price_approval_reason: 'Owner approved invoice variance' }],
  }, sessionToken);
  const first = await invoice('partial-invoice-1', 'INV-LAYER-1', 500);
  assert.equal(first.status, 201, JSON.stringify(await first.json()));
  const second = await invoice('partial-invoice-2', 'INV-LAYER-2', 600);
  assert.equal(second.status, 201, JSON.stringify(await second.json()));

  const saleBody = { business_date: '2026-12-24', total: 10, payment_mode: 'cash',
    items: [{ id: 'grn-layer-widget', qty: 1 }] };
  const sale1 = await f.call('/sales', { ...saleBody, client_ref: 'sell-layer-1' });
  assert.equal(sale1.status, 201, JSON.stringify(await sale1.json()));
  assert.equal(f.sqlite.prepare(`SELECT SUM(c.cost_paise) n FROM cogs_allocations c
    JOIN sale_lines sl ON sl.id = c.sale_line_id WHERE sl.sale_ref = 'sell-layer-1'`).get().n, 500);
  const sale2 = await f.call('/sales', { ...saleBody, client_ref: 'sell-layer-2' });
  assert.equal(sale2.status, 201, JSON.stringify(await sale2.json()));
  assert.equal(f.sqlite.prepare(`SELECT SUM(c.cost_paise) n FROM cogs_allocations c
    JOIN sale_lines sl ON sl.id = c.sale_line_id WHERE sl.sale_ref = 'sell-layer-2'`).get().n, 600);
  const lot = f.sqlite.prepare("SELECT qty_remaining_milli, cost_remaining_paise FROM stock_lots WHERE grn_line_id = ?").get(grnLineId);
  assert.equal(lot.qty_remaining_milli, 0);
  assert.equal(lot.cost_remaining_paise, 0);
});

test('PO over-receipt requires an owner and records the approval identity', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products (id, name, price, stock, category, kind)
    VALUES ('grn-over-widget', 'Widget', 1000, 0, 'misc', 'good')`).run();
  f.sqlite.prepare(`INSERT INTO parties (company_id, code, name, party_type)
    VALUES ('default', 'SUP-OVER', 'Supplier', 'supplier')`).run();
  const partyId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP-OVER'").get().id;
  f.sqlite.prepare(`INSERT INTO business_orders
    (id, company_id, order_type, party_id, order_date, status, subtotal_paise, client_ref, request_fingerprint)
    VALUES ('po-over', 'default', 'purchase', ?, '2026-12-20', 'open', 400, 'po-over-ref', 'fp')`).run(partyId);
  f.sqlite.prepare(`INSERT INTO business_order_lines
    (company_id, order_id, line_no, product_id, product_name, unit, quantity_milli, unit_price_paise, line_subtotal_paise)
    VALUES ('default', 'po-over', 1, 'grn-over-widget', 'Widget', 'pcs', 1000, 400, 400)`).run();
  const body = {
    client_ref: 'grn-over', business_date: '2026-12-24', supplier_name: 'Supplier', party_id: partyId,
    lines: [{ product_id: 'grn-over-widget', qty_milli: 1500,
      purchase_order_id: 'po-over', purchase_order_line_no: 1 }],
  };
  const ownerToken = f.sessionAdminToken();
  const receiverToken = f.sessionToken('inventory');
  const unauthorized = await f.call('/grns', {
    ...body,
    client_ref: 'grn-over-unauthorized',
    lines: [{ ...body.lines[0], allow_over_receipt: true, owner_approval_reason: 'Approve extra stock' }],
  }, receiverToken);
  assert.equal(unauthorized.status, 403, await unauthorized.text());
  const rejected = await f.call('/grns', body, ownerToken);
  assert.equal(rejected.status, 409, await rejected.text());
  const approved = await f.call('/grns', {
    ...body,
    lines: [{ ...body.lines[0], allow_over_receipt: true, owner_approval_reason: 'Owner accepts extra stock' }],
  }, ownerToken);
  assert.equal(approved.status, 201, await approved.text());
  const approval = f.sqlite.prepare(`SELECT over_receipt_approved, over_receipt_approval_user_id
    FROM goods_receipt_lines WHERE goods_receipt_id = (SELECT id FROM goods_receipts WHERE client_ref = 'grn-over')`).get();
  assert.equal(approval.over_receipt_approved, 1);
  assert.equal(approval.over_receipt_approval_user_id, 1);
});

test('database rejects a concurrent GRN that races the remaining PO quantity check', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products (id, name, price, stock, category, kind)
    VALUES ('grn-race-widget', 'Widget', 1000, 0, 'misc', 'good')`).run();
  f.sqlite.prepare(`INSERT INTO parties (company_id, code, name, party_type)
    VALUES ('default', 'SUP-RACE', 'Supplier', 'supplier')`).run();
  const partyId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP-RACE'").get().id;
  f.sqlite.prepare(`INSERT INTO business_orders
    (id, company_id, order_type, party_id, order_date, status, subtotal_paise, client_ref, request_fingerprint)
    VALUES ('po-race', 'default', 'purchase', ?, '2026-12-20', 'open', 400, 'po-race-ref', 'fp')`).run(partyId);
  f.sqlite.prepare(`INSERT INTO business_order_lines
    (company_id, order_id, line_no, product_id, product_name, unit, quantity_milli, unit_price_paise, line_subtotal_paise)
    VALUES ('default', 'po-race', 1, 'grn-race-widget', 'Widget', 'pcs', 1000, 400, 400)`).run();
  const ownerToken = f.sessionAdminToken();
  f.setBeforeBatch(() => {
    f.sqlite.prepare(`INSERT INTO goods_receipts
      (company_id, client_ref, business_date, supplier_name, party_id, total_cost_paise, request_fingerprint, actor_id)
      VALUES ('default', 'grn-race-winner', '2026-12-24', 'Supplier', ?, 400, '{}', 1)`).run(partyId);
    const receiptId = f.sqlite.prepare("SELECT id FROM goods_receipts WHERE client_ref = 'grn-race-winner'").get().id;
    f.sqlite.prepare(`INSERT INTO goods_receipt_lines
      (company_id, goods_receipt_id, line_no, product_id, quantity_milli, unit_cost_paise,
       cost_paise, cost_source, cost_status, purchase_order_id, purchase_order_line_no)
      VALUES ('default', ?, 1, 'grn-race-widget', 1000, 400, 400, 'approved_po', 'ready', 'po-race', 1)`)
      .run(receiptId);
  });
  const response = await f.call('/grns', {
    client_ref: 'grn-race-loser', business_date: '2026-12-24', supplier_name: 'Supplier', party_id: partyId,
    lines: [{ product_id: 'grn-race-widget', qty_milli: 1000,
      purchase_order_id: 'po-race', purchase_order_line_no: 1,
      delivery_unit_cost_paise: 450, delivery_document_ref: 'challan-race',
      delivery_price_approved: true, owner_approval_reason: 'Approve delivery document price' }],
  }, ownerToken);
  assert.equal(response.status, 409, await response.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM goods_receipts WHERE client_ref = 'grn-race-loser'").get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM goods_receipt_lines WHERE purchase_order_id = 'po-race'").get().n, 1);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM stock_lots WHERE product_id = 'grn-race-widget'").get().n, 0);
});
