/** Linked supplier debit notes against the approved purchase/GRN schema. */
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
  '0025_core_catalog_company_scope.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0019_parties.sql', '0020_party_transactions.sql', '0021_party_invoices.sql',
  '0022_stock_adjustments.sql',
  '0023_party_groups.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0018_auth_users_sessions.sql',
  '0040_locations.sql',
  '0050_quantity_milliunits.sql',
  '0051_stock_adjustment_quantity_milli.sql',
  '0052_item_party_attribution.sql',
  '0064_business_orders.sql',
  '0070_purchase_idempotency.sql',
  '0071_sale_document_details.sql', '0072_sale_eway_bill_number.sql',
  '0073_sale_line_display_and_discount.sql',
  '0102_goods_receipt_notes.sql', '0103_grn_invoice_matching.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, companyId = 'shop-a') {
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
  let beforeBatch;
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
        for (const statement of statements) results.push(await statement.run());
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
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return {
    sqlite,
    env,
    call,
    setBeforeBatch(hook) { beforeBatch = hook; },
  };
}

async function purchase(f, {
  productId = 'return-good', qty = 3, taxablePaise = 1000,
  supplierState = '19', paymentMode = 'credit', companyId,
} = {}) {
  if (companyId !== undefined) f.env.COMPANY_ID = companyId;
  const response = await f.call('/purchases', {
    method: 'POST',
    body: {
      supplier_name: 'Supplier A',
      supplier_gstin: '19ABCDE1234F1Z5',
      supplier_inv_no: `PUR-${crypto.randomUUID()}`,
      supplier_state: supplierState,
      payment_mode: paymentMode,
      lines: [{ product_id: productId, qty, taxable_paise: taxablePaise }],
    },
  });
  assert.equal(response.status, 201, await response.text());
  // The production purchase route owns invoice_date through SQLite's current
  // timestamp. Pin the disposable fixture before issuing notes with their
  // fixed 2026-10-08..10 dates, so the test remains deterministic across days.
  const fixturePurchaseDate = '2026-10-07 00:00:00';
  const created = f.sqlite.prepare('SELECT id FROM purchases ORDER BY id DESC LIMIT 1').get();
  f.sqlite.prepare('UPDATE purchases SET invoice_date = ? WHERE id = ?')
    .run(fixturePurchaseDate, created.id);
  return {
    purchase: f.sqlite.prepare('SELECT * FROM purchases ORDER BY id DESC LIMIT 1').get(),
    line: f.sqlite.prepare('SELECT * FROM purchase_lines ORDER BY id DESC LIMIT 1').get(),
  };
}

function seedProduct(f, id = 'return-good', companyId = 'shop-a') {
  f.sqlite.prepare(`INSERT INTO products
    (id, company_id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES (?, ?, 'Return good', 500, 'returns', 'good', '2106', 1800, 'PCS')`).run(id, companyId);
}

function journal(f, ref) {
  return f.sqlite.prepare(`
    SELECT vl.account_code, vl.debit_paise, vl.credit_paise
      FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
     WHERE v.type = 'debit_note' AND v.ref = ?
     ORDER BY vl.account_code
  `).all(ref).map(row => ({ ...row }));
}

function snapshot(f) {
  return {
    purchases: f.sqlite.prepare('SELECT COUNT(*) AS n FROM purchases').get().n,
    notes: f.sqlite.prepare('SELECT COUNT(*) AS n FROM purchase_debit_notes').get().n,
    lines: f.sqlite.prepare('SELECT COUNT(*) AS n FROM purchase_debit_note_lines').get().n,
    allocations: f.sqlite.prepare('SELECT COUNT(*) AS n FROM purchase_return_allocations').get().n,
    vouchers: f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type = 'debit_note'").get().n,
    series: f.sqlite.prepare("SELECT COALESCE(last_no, 0) AS n FROM invoice_series WHERE series = 'DN' AND fy = '26-27'").get()?.n ?? 0,
    lots: f.sqlite.prepare('SELECT qty_remaining, cost_remaining_paise FROM stock_lots ORDER BY id').all(),
  };
}

test('linked intra-state debit note removes FIFO stock and reverses exact input GST', async t => {
  const f = fixture(t);
  seedProduct(f);
  const { purchase: source, line } = await purchase(f);

  const body = {
    client_ref: 'debit-note-intra-1',
    original_purchase_id: source.id,
    lines: [{ purchase_line_id: line.id, qty: 1 }],
    reason: 'wrong_item',
    note_date: '2026-10-08',
    source: 'web',
  };
  const response = await f.call('/debit-notes', { method: 'POST', body });
  const responseText = await response.text();
  assert.equal(response.status, 201, responseText);
  const result = JSON.parse(responseText);
  assert.equal(result.debit_note_no, 'DN/26-27/0001');
  assert.equal(result.client_ref, body.client_ref);
  assert.equal(result.purchase_id, source.id);
  assert.equal(result.purchase_client_ref, source.client_ref);
  assert.deepEqual(result.lines.map(line => ({
    purchase_line_id: line.purchase_line_id,
    product_id: line.product_id,
    quantity: line.quantity,
    allocations: line.allocations,
  })), [{
    purchase_line_id: line.id,
    product_id: 'return-good',
    quantity: 1,
    allocations: [{ remote_lot_id: result.lines[0].allocations[0].remote_lot_id, quantity: 1, cost_paise: 333 }],
  }]);
  assert.equal(result.voucher_lines.reduce((sum, item) => sum + item.debit_paise, 0), 393);
  assert.equal(result.voucher_lines.reduce((sum, item) => sum + item.credit_paise, 0), 393);

  const note = f.sqlite.prepare('SELECT * FROM purchase_debit_notes WHERE client_ref = ?').get(body.client_ref);
  assert.deepEqual({
    stock_cost_paise: note.stock_cost_paise,
    cgst_paise: note.cgst_paise,
    sgst_paise: note.sgst_paise,
    igst_paise: note.igst_paise,
    total_paise: note.total_paise,
  }, { stock_cost_paise: 333, cgst_paise: 30, sgst_paise: 30, igst_paise: 0, total_paise: 393 });

  assert.deepEqual(journal(f, body.client_ref), [
    { account_code: '1200', debit_paise: 0, credit_paise: 333 },
    { account_code: '1300', debit_paise: 0, credit_paise: 30 },
    { account_code: '1310', debit_paise: 0, credit_paise: 30 },
    { account_code: '2000', debit_paise: 393, credit_paise: 0 },
  ]);
  assert.deepEqual({ ...f.sqlite.prepare('SELECT qty_remaining, cost_remaining_paise FROM stock_lots WHERE purchase_line_id = ?').get(line.id) }, {
    qty_remaining: 2, cost_remaining_paise: 667,
  });
  assert.deepEqual({ ...f.sqlite.prepare(`SELECT returnable_qty, taxable_returnable_paise,
      cgst_returnable_paise, sgst_returnable_paise, stock_cost_returnable_paise
      FROM purchase_lines WHERE id = ?`).get(line.id) }, {
    returnable_qty: 2, taxable_returnable_paise: 667,
    cgst_returnable_paise: 60, sgst_returnable_paise: 60,
    stock_cost_returnable_paise: 667,
  });
  const trial = f.sqlite.prepare('SELECT SUM(debit_paise) AS dr, SUM(credit_paise) AS cr FROM voucher_lines').get();
  assert.equal(trial.dr, trial.cr);
});

test('inter-state and non-creditable purchases use frozen original tax treatment', async t => {
  const interstate = fixture(t);
  seedProduct(interstate, 'igst-good');
  const { purchase: source, line } = await purchase(interstate, { productId: 'igst-good', supplierState: '27' });
  const response = await interstate.call('/debit-notes', { method: 'POST', body: {
    client_ref: 'debit-note-igst-1', original_purchase_id: source.id,
    lines: [{ purchase_line_id: line.id, qty: 1 }], reason: 'quality_issue', note_date: '2026-10-08',
  }});
  assert.equal(response.status, 201, await response.text());
  assert.deepEqual(journal(interstate, 'debit-note-igst-1'), [
    { account_code: '1200', debit_paise: 0, credit_paise: 333 },
    { account_code: '1320', debit_paise: 0, credit_paise: 60 },
    { account_code: '2000', debit_paise: 393, credit_paise: 0 },
  ]);

  const nonCreditable = fixture(t);
  seedProduct(nonCreditable, 'composition-good');
  await nonCreditable.call('/settings', { method: 'PUT', body: { gst_registration: 'composition' } });
  const composition = await purchase(nonCreditable, { productId: 'composition-good' });
  const note = await nonCreditable.call('/debit-notes', { method: 'POST', body: {
    client_ref: 'debit-note-composition-1', original_purchase_id: composition.purchase.id,
    lines: [{ purchase_line_id: composition.line.id, qty: 1 }], reason: 'excess_supply', note_date: '2026-10-08',
  }});
  assert.equal(note.status, 201, await note.text());
  assert.deepEqual(journal(nonCreditable, 'debit-note-composition-1'), [
    { account_code: '1200', debit_paise: 0, credit_paise: 393 },
    { account_code: '2000', debit_paise: 393, credit_paise: 0 },
  ]);
});

test('multiple partial debit notes conserve FIFO cost, tax and numbering exactly', async t => {
  const f = fixture(t);
  seedProduct(f);
  const { purchase: source, line } = await purchase(f);
  const notes = [];
  for (const [i, client_ref] of ['debit-note-partial-1', 'debit-note-partial-2', 'debit-note-partial-3'].entries()) {
    const response = await f.call('/debit-notes', { method: 'POST', body: {
      client_ref, original_purchase_id: source.id,
      lines: [{ purchase_line_id: line.id, qty: 1 }], reason: 'damaged_in_transit',
      note_date: `2026-10-${String(8 + i).padStart(2, '0')}`,
    }});
    assert.equal(response.status, 201, `partial ${i + 1}: ${await response.text()}`);
    notes.push({ ...f.sqlite.prepare('SELECT stock_cost_paise, cgst_paise, sgst_paise FROM purchase_debit_notes WHERE client_ref = ?').get(client_ref) });
  }
  assert.deepEqual(notes, [
    { stock_cost_paise: 333, cgst_paise: 30, sgst_paise: 30 },
    { stock_cost_paise: 334, cgst_paise: 30, sgst_paise: 30 },
    { stock_cost_paise: 333, cgst_paise: 30, sgst_paise: 30 },
  ]);
  assert.deepEqual({ ...f.sqlite.prepare('SELECT qty_remaining, cost_remaining_paise FROM stock_lots WHERE purchase_line_id = ?').get(line.id) }, {
    qty_remaining: 0, cost_remaining_paise: 0,
  });
  assert.equal(f.sqlite.prepare('SELECT returnable_qty FROM purchase_lines WHERE id = ?').get(line.id).returnable_qty, 0);
  assert.equal(f.sqlite.prepare("SELECT last_no FROM invoice_series WHERE series = 'DN' AND fy = '26-27'").get().last_no, 3);
});

test('supplier debit note returns only on-hand stock from its matched GRN invoice line', async t => {
  const f = fixture(t);
  seedProduct(f);
  const { purchase: original, line } = await purchase(f, { qty: 3, taxablePaise: 900 });
  f.sqlite.prepare(`INSERT INTO goods_receipts
    (company_id, client_ref, business_date, supplier_name, total_cost_paise, request_fingerprint)
    VALUES ('shop-a', 'return-grn', '2026-10-08', 'Supplier A', 900, '{}')`).run();
  const receiptId = f.sqlite.prepare("SELECT id FROM goods_receipts WHERE client_ref = 'return-grn'").get().id;
  f.sqlite.prepare(`INSERT INTO goods_receipt_lines
    (company_id, goods_receipt_id, line_no, product_id, quantity_milli,
     unit_cost_paise, cost_paise, cost_source, cost_status)
    VALUES ('shop-a', ?, 1, ?, 3000, 200, 600, 'approved_po', 'ready')`)
    .run(receiptId, line.product_id);
  const grnLineId = f.sqlite.prepare('SELECT id FROM goods_receipt_lines').get().id;
  f.sqlite.prepare('UPDATE purchase_lines SET grn_line_id = ? WHERE id = ?').run(grnLineId, line.id);
  f.sqlite.prepare(`UPDATE stock_lots
    SET grn_line_id = ?, purchase_line_id = NULL, cost_in_paise = 600, cost_remaining_paise = 600
    WHERE purchase_line_id = ?`)
    .run(grnLineId, line.id);
  f.sqlite.prepare(`INSERT INTO grn_invoice_matches
    (company_id, grn_line_id, purchase_id, purchase_line_id,
     matched_start_qty_milli, matched_quantity_milli, matched_on_hand_qty_milli,
     provisional_cost_paise, invoice_cost_paise, inventory_variance_paise, cogs_variance_paise)
    VALUES ('shop-a', ?, ?, ?, 0, 3000, 3000, 600, 900, 300, 0)`)
    .run(grnLineId, original.id, line.id);

  const sale = await f.call('/sales', { method: 'POST', body: {
    client_ref: 'return-grn-sale', total: 100, payment_mode: 'cash',
    items: [{ id: line.product_id, qty: 1 }],
  } });
  assert.equal(sale.status, 201, await sale.text());
  const noteBody = {
    client_ref: 'return-grn-note', original_purchase_id: original.id,
    lines: [{ purchase_line_id: line.id, qty: 2 }], reason: 'quality_issue', note_date: '2026-10-08',
  };
  const response = await f.call('/debit-notes', { method: 'POST', body: noteBody });
  assert.equal(response.status, 201, await response.text());
  assert.deepEqual({ ...f.sqlite.prepare('SELECT qty_remaining, cost_remaining_paise FROM stock_lots WHERE grn_line_id = ?')
    .get(grnLineId) }, { qty_remaining: 0, cost_remaining_paise: 0 });
  assert.equal(f.sqlite.prepare('SELECT qty FROM purchase_return_allocations WHERE purchase_line_id = ?')
    .get(line.id).qty, 2);
  const retry = await f.call('/debit-notes', { method: 'POST', body: noteBody });
  assert.equal(retry.status, 200);
  assert.equal((await retry.json()).duplicate, true);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM purchase_return_allocations WHERE purchase_line_id = ?')
    .get(line.id).n, 1);
  const overReturn = await f.call('/debit-notes', { method: 'POST', body: {
    ...noteBody, client_ref: 'return-grn-note-2', lines: [{ purchase_line_id: line.id, qty: 1 }],
  } });
  assert.equal(overReturn.status, 409);
});

test('partial invoices keep supplier returns inside their own FIFO cost segments', async t => {
  const f = fixture(t);
  seedProduct(f);
  f.sqlite.prepare(`INSERT INTO goods_receipts
    (company_id, client_ref, business_date, supplier_name, total_cost_paise, request_fingerprint)
    VALUES ('shop-a', 'partial-return-grn', '2026-10-08', 'Supplier A', 1200, '{}')`).run();
  const receiptId = f.sqlite.prepare("SELECT id FROM goods_receipts WHERE client_ref = 'partial-return-grn'").get().id;
  f.sqlite.prepare(`INSERT INTO goods_receipt_lines
    (company_id, goods_receipt_id, line_no, product_id, quantity_milli,
     unit_cost_paise, cost_paise, cost_source, cost_status)
    VALUES ('shop-a', ?, 1, 'return-good', 3000, 400, 1200, 'approved_po', 'ready')`).run(receiptId);
  const grnLineId = f.sqlite.prepare('SELECT id FROM goods_receipt_lines ORDER BY id DESC LIMIT 1').get().id;
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, qty_in_milli, qty_remaining_milli,
     cost_in_paise, cost_remaining_paise, received_at, company_id, grn_line_id, cost_pending)
    VALUES ('return-good', 3, 3, 3000, 3000, 1200, 1200, '2026-10-08', 'shop-a', ?, 0)`).run(grnLineId);

  async function invoice(clientRef, qty, taxablePaise) {
    const response = await f.call('/purchases', { method: 'POST', body: {
      client_ref: clientRef, supplier_name: 'Supplier A', supplier_inv_no: clientRef,
      business_date: '2026-10-08', payment_mode: 'credit',
      lines: [{ product_id: 'return-good', qty, taxable_paise: taxablePaise,
        gst_rate_bps: 0, tax_paise: 0, grn_line_id: grnLineId }],
    } });
    assert.equal(response.status, 201, await response.text());
    const purchase = f.sqlite.prepare('SELECT id FROM purchases WHERE client_ref = ?').get(clientRef);
    const line = f.sqlite.prepare('SELECT id FROM purchase_lines WHERE purchase_id = ?').get(purchase.id);
    return { purchaseId: purchase.id, lineId: line.id };
  }
  const first = await invoice('partial-grn-invoice-1', 1, 500);
  const second = await invoice('partial-grn-invoice-2', 2, 1200);
  const sale = await f.call('/sales', { method: 'POST', body: {
    client_ref: 'partial-grn-return-sale', total: 100, payment_mode: 'cash',
    items: [{ id: 'return-good', qty: 1 }],
  } });
  assert.equal(sale.status, 201, await sale.text());
  assert.equal(f.sqlite.prepare(`SELECT SUM(cost_paise) AS n FROM cogs_allocations c
    JOIN sale_lines sl ON sl.id = c.sale_line_id WHERE sl.sale_ref = 'partial-grn-return-sale'`).get().n, 500);

  const firstLineReturn = await f.call('/debit-notes', { method: 'POST', body: {
    client_ref: 'return-sold-first-invoice', original_purchase_id: first.purchaseId,
    lines: [{ purchase_line_id: first.lineId, qty: 1 }], reason: 'quality_issue', note_date: '2026-10-08',
  } });
  assert.equal(firstLineReturn.status, 409, await firstLineReturn.text());
  const partialReturn = await f.call('/debit-notes', { method: 'POST', body: {
    client_ref: 'return-second-invoice-part-1', original_purchase_id: second.purchaseId,
    lines: [{ purchase_line_id: second.lineId, qty: 1 }], reason: 'quality_issue', note_date: '2026-10-08',
  } });
  assert.equal(partialReturn.status, 201, await partialReturn.text());
  assert.equal(f.sqlite.prepare('SELECT cost_paise FROM purchase_return_allocations WHERE purchase_line_id = ?')
    .get(second.lineId).cost_paise, 600);
  const finalReturn = await f.call('/debit-notes', { method: 'POST', body: {
    client_ref: 'return-second-invoice-part-2', original_purchase_id: second.purchaseId,
    lines: [{ purchase_line_id: second.lineId, qty: 1 }], reason: 'quality_issue', note_date: '2026-10-08',
  } });
  assert.equal(finalReturn.status, 201, await finalReturn.text());
  assert.deepEqual({ ...f.sqlite.prepare('SELECT qty_remaining_milli, cost_remaining_paise FROM stock_lots WHERE grn_line_id = ?')
    .get(grnLineId) }, { qty_remaining_milli: 0, cost_remaining_paise: 0 });
  assert.equal(f.sqlite.prepare('SELECT SUM(cost_paise) AS n FROM purchase_return_allocations WHERE purchase_line_id = ?')
    .get(second.lineId).n, 1200);
});

test('exact retries are idempotent and changed bodies under one key conflict', async t => {
  const f = fixture(t);
  seedProduct(f);
  const { purchase: source, line } = await purchase(f);
  const body = {
    client_ref: 'debit-note-retry-1', original_purchase_id: source.id,
    lines: [{ purchase_line_id: line.id, qty: 1 }], reason: 'wrong_item', note_date: '2026-10-08',
  };
  const first = await f.call('/debit-notes', { method: 'POST', body });
  assert.equal(first.status, 201);
  const firstResult = await first.json();
  const before = snapshot(f);
  const retry = await f.call('/debit-notes', { method: 'POST', body });
  assert.equal(retry.status, 200);
  assert.deepEqual(await retry.json(), { ...firstResult, duplicate: true });
  assert.deepEqual(snapshot(f), before);

  const conflict = await f.call('/debit-notes', { method: 'POST', body: {
    ...body, lines: [{ purchase_line_id: line.id, qty: 2 }],
  }});
  assert.equal(conflict.status, 409);
  assert.deepEqual(snapshot(f), before);
});

test('invalid, sold, standalone and cross-company returns write nothing', async t => {
  const f = fixture(t);
  seedProduct(f);
  const { purchase: source, line } = await purchase(f, { qty: 1, taxablePaise: 500 });
  const sale = await f.call('/sales', { method: 'POST', body: {
    client_ref: 'sale-before-debit-note', total: 500,
    items: [{ id: 'return-good', qty: 1 }],
  }});
  assert.equal(sale.status, 201, await sale.text());
  const beforeSold = snapshot(f);
  const sold = await f.call('/debit-notes', { method: 'POST', body: {
    client_ref: 'debit-note-sold-1', original_purchase_id: source.id,
    lines: [{ purchase_line_id: line.id, qty: 1 }], reason: 'wrong_item', note_date: '2026-10-08',
  }});
  assert.equal(sold.status, 409);
  assert.deepEqual(snapshot(f), beforeSold);

  const standalone = await f.call('/debit-notes', { method: 'POST', body: {
    client_ref: 'debit-note-standalone-1', lines: [{ purchase_line_id: line.id, qty: 1 }],
    reason: 'wrong_item', note_date: '2026-10-08',
  }});
  assert.equal(standalone.status, 400);
  assert.deepEqual(snapshot(f), beforeSold);

  f.env.COMPANY_ID = 'shop-b';
  seedProduct(f, 'other-return-good', 'shop-b');
  const other = await purchase(f, { companyId: 'shop-b', productId: 'other-return-good' });
  f.env.COMPANY_ID = 'shop-a';
  const crossCompany = await f.call('/debit-notes', { method: 'POST', body: {
    client_ref: 'debit-note-cross-company-1', original_purchase_id: other.purchase.id,
    lines: [{ purchase_line_id: other.line.id, qty: 1 }], reason: 'wrong_item', note_date: '2026-10-08',
  }});
  assert.equal(crossCompany.status, 404);
});

test('stale stock and returnable counters roll back the entire debit note batch', async t => {
  const f = fixture(t);
  seedProduct(f);
  const { purchase: source, line } = await purchase(f);
  const before = snapshot(f);
  f.setBeforeBatch(async () => {
    f.sqlite.prepare('UPDATE stock_lots SET qty_remaining = qty_remaining - 1, cost_remaining_paise = cost_remaining_paise - 333 WHERE purchase_line_id = ?').run(line.id);
  });
  const response = await f.call('/debit-notes', { method: 'POST', body: {
    client_ref: 'debit-note-stale-1', original_purchase_id: source.id,
    lines: [{ purchase_line_id: line.id, qty: 1 }], reason: 'wrong_item', note_date: '2026-10-08',
  }});
  assert.equal(response.status, 409);
  const after = snapshot(f);
  assert.equal(after.purchases, before.purchases);
  assert.equal(after.notes, before.notes);
  assert.equal(after.lines, before.lines);
  assert.equal(after.allocations, before.allocations);
  assert.equal(after.vouchers, before.vouchers);
  assert.equal(after.series, before.series);
  assert.deepEqual({ ...after.lots.find(lot => lot.qty_remaining === 2) }, { qty_remaining: 2, cost_remaining_paise: 667 });
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM purchase_debit_notes').get().n, 0);
});
