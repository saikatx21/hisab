/** Credit-note HTTP creation against the reviewed 0001–0005 schema. */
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
  '0024_companies.sql',
  '0025_core_catalog_company_scope.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0019_parties.sql', '0020_party_transactions.sql', '0021_party_invoices.sql',
  '0022_stock_adjustments.sql', '0023_party_groups.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql', '0040_locations.sql', '0041_bank_accounts.sql',
  '0049_import_template_fields.sql', '0050_quantity_milliunits.sql',
  '0051_stock_adjustment_quantity_milli.sql', '0052_item_party_attribution.sql',
  '0070_purchase_idempotency.sql',
  '0071_sale_document_details.sql', '0072_sale_eway_bill_number.sql',
  '0073_sale_line_display_and_discount.sql',
  '0054_sale_payment_bank_account.sql', '0057_cheque_accounts.sql', '0058_cheque_instruments.sql',
  '0079_credit_note_tax_evidence.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  sqlite.exec(`CREATE TABLE offline_sync_device_events (
    company_id TEXT NOT NULL, after_json TEXT NOT NULL
  )`);
  sqlite.exec(readFileSync(new URL('../migrations/0097_local_primary_writer_credit_note_fence.sql', import.meta.url), 'utf8'));
  sqlite.exec(readFileSync(new URL('../migrations/0098_company_scoped_voucher_ref.sql', import.meta.url), 'utf8'));
  sqlite.exec(readFileSync(new URL('../migrations/0099_credit_note_request_fingerprint.sql', import.meta.url), 'utf8'));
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
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN, ENVIRONMENT: 'test' };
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

test('a credit note cannot see a sale from another company', async t => {
  const f = fixture(t);
  f.env.COMPANY_ID = 'shop-a';
  f.sqlite.prepare(`INSERT INTO products
    (id, company_id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES ('cross-refund-good', 'shop-a', 'Cross refund good', 250, 'refunds', 'good', '2106', 0, 'PCS')`).run();
  f.sqlite.prepare(`INSERT INTO stock_lots
    (company_id, product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at)
    VALUES ('shop-a', 'cross-refund-good', 1, 1, 100, 100, '2026-01-01 00:00:00')`).run();
  const saleRef = 'cross-company-refund-sale';
  assert.equal((await f.call('/sales', {
    method: 'POST', body: { client_ref: saleRef, total: 250, items: [{ id: 'cross-refund-good', qty: 1 }] },
  })).status, 201);
  const saleLine = f.sqlite.prepare('SELECT id FROM sale_lines WHERE sale_ref = ?').get(saleRef);

  f.env.COMPANY_ID = 'shop-b';
  const response = await f.call('/credit-notes', {
    method: 'POST', body: {
      client_ref: 'cross-company-refund-note', original_sale_ref: saleRef,
      lines: [{ sale_line_id: saleLine.id, qty: 1 }], stock_return_mode: 'original_lot',
    },
  });
  assert.equal(response.status, 404);
});

test('creates an atomic credit note against a real sale', async t => {
  const f = fixture(t);
  const prefixUpdate = await f.call('/settings', {
    token: ADMIN, method: 'PUT', body: { credit_note_series: 'CRN' },
  });
  assert.equal(prefixUpdate.status, 200);
  f.sqlite.prepare(`INSERT INTO products
    (id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES ('refund-good', 'Refund good', 250, 'refunds', 'good', '2106', 1800, 'PCS')`).run();
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at)
    VALUES ('refund-good', 2, 2, 1000, 1000, '2026-01-01 00:00:00')`).run();

  const saleRef = 'sale-for-credit-note-1';
  const sale = await f.call('/sales', {
    method: 'POST',
    body: {
      client_ref: saleRef,
      total: 500,
      items: [{ id: 'refund-good', qty: 2 }],
      payment_mode: 'card',
    },
  });
  assert.equal(sale.status, 201);

  const saleLine = f.sqlite.prepare(
    'SELECT id FROM sale_lines WHERE sale_ref = ?'
  ).get(saleRef);
  const body = {
    client_ref: 'credit-note-http-1',
    original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }],
    refund_mode: 'cash',
    stock_return_mode: 'original_lot',
    tax_adjusted: 0,
  };

  const response = await f.call('/credit-notes', { method: 'POST', body });
  assert.equal(response.status, 201);
  const result = await response.json();
  assert.match(result.credit_note_no, /^CRN\/\d{2}-\d{2}\/\d{4}$/);
  assert.equal(
    f.sqlite.prepare("SELECT last_no FROM invoice_series WHERE series = 'CRN'").get().last_no,
    1,
  );

  const note = f.sqlite.prepare(
    'SELECT * FROM credit_notes WHERE client_ref = ?'
  ).get(body.client_ref);
  assert.equal(note.sale_ref, saleRef);
  assert.equal(note.total_paise, 300);
  assert.equal(note.cogs_reversed_paise, 500);
  assert.equal(note.tax_adjusted, 0);
  assert.equal(note.gstr1_table, 'none');

  const counter = f.sqlite.prepare(`
    SELECT qty_returnable, taxable_returnable_paise, cgst_returnable_paise,
           sgst_returnable_paise, igst_returnable_paise
      FROM sale_lines WHERE id = ?
  `).get(saleLine.id);
  assert.deepEqual({ ...counter }, {
    qty_returnable: 1, taxable_returnable_paise: 212,
    cgst_returnable_paise: 19, sgst_returnable_paise: 19,
    igst_returnable_paise: 0,
  });

  const allocation = f.sqlite.prepare(`
    SELECT qty, cost_paise, mode, lot_id
      FROM return_allocations
     WHERE credit_note_line_id = (SELECT id FROM credit_note_lines WHERE note_ref = ?)
  `).get(body.client_ref);
  assert.equal(allocation.qty, 1);
  assert.equal(allocation.cost_paise, 500);
  assert.equal(allocation.mode, 'original_lot');
  assert.ok(allocation.lot_id > 0);

  const lot = f.sqlite.prepare(
    'SELECT qty_remaining, cost_remaining_paise FROM stock_lots WHERE product_id = ?'
  ).get('refund-good');
  assert.deepEqual({ ...lot }, { qty_remaining: 1, cost_remaining_paise: 500 });

  const journal = f.sqlite.prepare(`
    SELECT vl.account_code, vl.debit_paise, vl.credit_paise
      FROM voucher_lines vl
      JOIN vouchers v ON v.id = vl.voucher_id
     WHERE v.type = 'credit_note' AND v.ref = ?
     ORDER BY vl.account_code
  `).all(body.client_ref);
  assert.deepEqual(journal.map(row => [row.account_code, row.debit_paise, row.credit_paise]), [
    ['1000', 0, 300], ['1200', 500, 0], ['4000', 212, 0],
    ['5000', 0, 500], ['5900', 50, 0], ['5910', 38, 0],
  ]);
  const trialBalance = f.sqlite.prepare(`
    SELECT COALESCE(SUM(debit_paise), 0) AS debits,
           COALESCE(SUM(credit_paise), 0) AS credits
      FROM voucher_lines
  `).get();
  assert.equal(trialBalance.debits, trialBalance.credits);
});

test('local primary-writer history fences credit-note POST only for its company', async t => {
  const f = fixture(t);
  f.env.COMPANY_ID = 'default';
  const rows = await serviceSale(f, [40]);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', '{"is_primary_writer":true}');

  const blocked = await f.call('/credit-notes', { method: 'POST', body: returnBody(rows[0].id) });
  assert.equal(blocked.status, 409);
  assert.deepEqual(await blocked.json(), { error: 'local_primary_writer_owns_credit_notes' });
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM credit_notes').get().n, 0);

  const detail = await f.call('/admin/sales/service-refund-sale');
  assert.equal(detail.status, 200);
  const report = await f.call('/reports/gstr1');
  assert.equal(report.status, 200);

  f.env.COMPANY_ID = 'other-company';
  const otherRows = await serviceSale(f, [40], 'other-company-refund-sale');
  const otherCompany = await f.call('/credit-notes', {
    method: 'POST', body: returnBody(otherRows[0].id, 'other-company-credit-note', 'other-company-refund-sale'),
  });
  assert.equal(otherCompany.status, 201);
});

test('credit-note D1 trigger fences direct inserts only for assigned company', async t => {
  const f = fixture(t);
  await serviceSale(f, [40]);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', '{"is_primary_writer":true}');
  const insert = company => f.sqlite.prepare(`INSERT INTO credit_notes
    (client_ref, company_id, sale_ref, original_invoice_date, registration, stock_return_mode)
    VALUES (?, ?, 'service-refund-sale', '2026-01-01', 'regular', 'none')`).run(`direct-${company}`, company);
  assert.throws(() => insert('default'), /local_primary_writer_owns_credit_notes/);
  assert.doesNotThrow(() => insert('other-company'));
});

test('split sale stores payment allocations and posts exact settlement debits', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products
    (id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES ('split-good', 'Split good', 250, 'split', 'good', '2106', 1800, 'PCS')`).run();
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at)
    VALUES ('split-good', 4, 4, 2000, 2000, '2026-01-01 00:00:00')`).run();

  const saleRef = 'sale-for-split-payment-1';
  const body = {
    client_ref: saleRef,
    total: 500,
    items: [{ id: 'split-good', qty: 2 }],
    payments: [
      { payment_mode: 'cash', amount_paise: 200 },
      { payment_mode: 'upi', amount_paise: 300 },
    ],
  };
  const response = await f.call('/sales', {
    method: 'POST',
    body,
  });
  assert.equal(response.status, 201);

  const retry = await f.call('/sales', { method: 'POST', body });
  assert.equal(retry.status, 200);
  assert.deepEqual(await retry.json(), { ok: true, duplicate: true });

  const sale = f.sqlite.prepare(
    'SELECT payment_mode FROM sales WHERE client_ref = ?'
  ).get(saleRef);
  assert.equal(sale.payment_mode, 'split');

  const payments = f.sqlite.prepare(
    'SELECT payment_mode, amount_paise FROM sale_payments WHERE sale_ref = ? ORDER BY payment_mode'
  ).all(saleRef);
  assert.deepEqual(payments.map(row => ({ ...row })), [
    { payment_mode: 'cash', amount_paise: 200 },
    { payment_mode: 'upi', amount_paise: 300 },
  ]);

  const journal = f.sqlite.prepare(`
    SELECT vl.account_code, vl.debit_paise
      FROM voucher_lines vl
      JOIN vouchers v ON v.id = vl.voucher_id
     WHERE v.type = 'sale' AND v.ref = ?
       AND vl.debit_paise > 0
       AND vl.account_code IN ('1000', '1010')
     ORDER BY vl.account_code
  `).all(saleRef);
  assert.deepEqual(journal.map(row => ({ ...row })), [
    { account_code: '1000', debit_paise: 200 },
    { account_code: '1010', debit_paise: 300 },
  ]);

  const trialBalance = f.sqlite.prepare(`
    SELECT COALESCE(SUM(debit_paise), 0) AS debits,
           COALESCE(SUM(credit_paise), 0) AS credits
      FROM voucher_lines
  `).get();
  assert.equal(trialBalance.debits, trialBalance.credits);
});

test('cheque credit-note refund stores an issued instrument in the same ledger batch', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products
    (id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES ('cheque-refund-good', 'Cheque refund good', 250, 'refunds', 'good', '2106', 0, 'PCS')`).run();
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at)
    VALUES ('cheque-refund-good', 1, 1, 100, 100, '2026-01-01 00:00:00')`).run();
  const saleRef = 'sale-for-cheque-refund';
  const sale = await f.call('/sales', { method: 'POST', body: {
    client_ref: saleRef, total: 250, items: [{ id: 'cheque-refund-good', qty: 1 }], payment_mode: 'cash',
  } });
  assert.equal(sale.status, 201, await sale.text());
  const saleLine = f.sqlite.prepare('SELECT id FROM sale_lines WHERE sale_ref = ?').get(saleRef);
  const bad = await f.call('/credit-notes', { method: 'POST', body: {
    client_ref: 'cheque-refund-missing', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cheque', stock_return_mode: 'original_lot',
  } });
  assert.equal(bad.status, 400);
  const response = await f.call('/credit-notes', { method: 'POST', body: {
    client_ref: 'cheque-refund-1', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cheque', stock_return_mode: 'original_lot',
    cheque: { instrument_number: '778899', instrument_date: '2026-01-02', bank_name: 'Refund Bank' },
  } });
  assert.equal(response.status, 201, await response.text());
  const instrument = f.sqlite.prepare("SELECT direction, amount_paise, instrument_last4 FROM cheque_instruments WHERE source_type = 'credit_note' AND source_ref = ?").get('cheque-refund-1');
  const note = f.sqlite.prepare('SELECT total_paise FROM credit_notes WHERE client_ref = ?').get('cheque-refund-1');
  assert.deepEqual({ ...instrument }, { direction: 'issued', amount_paise: note.total_paise, instrument_last4: '8899' });
  const fingerprint = f.sqlite.prepare('SELECT request_fingerprint FROM credit_notes WHERE client_ref = ?').get('cheque-refund-1').request_fingerprint;
  assert.match(fingerprint, /^[0-9a-f]{64}$/);
  assert.equal(fingerprint.includes('778899'), false);
  const retry = await f.call('/credit-notes', { method: 'POST', body: {
    client_ref: 'cheque-refund-1', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cheque', stock_return_mode: 'original_lot',
    cheque: { instrument_number: '778899', instrument_date: '2026-01-02', bank_name: 'Refund Bank' },
  } });
  assert.equal(retry.status, 200);
  const changedCheque = await f.call('/credit-notes', { method: 'POST', body: {
    client_ref: 'cheque-refund-1', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cheque', stock_return_mode: 'original_lot',
    cheque: { instrument_number: '008899', instrument_date: '2026-01-02', bank_name: 'Refund Bank' },
  } });
  assert.equal(changedCheque.status, 409);
  f.sqlite.prepare('UPDATE credit_notes SET request_fingerprint = NULL WHERE client_ref = ?').run('cheque-refund-1');
  const legacyRetry = await f.call('/credit-notes', { method: 'POST', body: {
    client_ref: 'cheque-refund-1', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cheque', stock_return_mode: 'original_lot',
    cheque: { instrument_number: '778899', instrument_date: '2026-01-02', bank_name: 'Refund Bank' },
  } });
  assert.equal(legacyRetry.status, 200);
  const legacyChangedCheque = await f.call('/credit-notes', { method: 'POST', body: {
    client_ref: 'cheque-refund-1', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cheque', stock_return_mode: 'original_lot',
    cheque: { instrument_number: '008899', instrument_date: '2026-01-02', bank_name: 'Refund Bank' },
  } });
  assert.equal(legacyChangedCheque.status, 409);
  const voucherLine = f.sqlite.prepare("SELECT vl.credit_paise FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = 'credit_note' AND v.ref = ? AND vl.account_code = '2040'").get('cheque-refund-1');
  assert.equal(voucherLine.credit_paise, note.total_paise);
});

test('split payment validation rejects malformed or mismatched allocations', async t => {
  const f = fixture(t);
  const base = {
    client_ref: 'split-payment-invalid-1',
    total: 500,
    items: [{ id: 'not-read-after-validation', qty: 1 }],
  };

  for (const payments of [
    [{ payment_mode: 'cash', amount_paise: 0 }],
    [{ payment_mode: 'cheque', amount_paise: 500 }],
    [
      { payment_mode: 'cash', amount_paise: 250 },
      { payment_mode: 'cash', amount_paise: 250 },
    ],
  ]) {
    const response = await f.call('/sales', {
      method: 'POST',
      body: { ...base, client_ref: `${base.client_ref}-${payments.length}`, payments },
    });
    assert.equal(response.status, 400);
  }

  f.sqlite.prepare(`INSERT INTO products
    (id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES ('mismatch-good', 'Mismatch good', 250, 'split', 'good', '2106', 1800, 'PCS')`).run();
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at)
    VALUES ('mismatch-good', 2, 2, 1000, 1000, '2026-01-01 00:00:00')`).run();

  const mismatch = await f.call('/sales', {
    method: 'POST',
    body: {
      client_ref: 'split-payment-mismatch-1',
      total: 500,
      items: [{ id: 'mismatch-good', qty: 2 }],
      payments: [{ payment_mode: 'cash', amount_paise: 499 }],
    },
  });
  assert.equal(mismatch.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM sales').get().n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM sale_payments').get().n, 0);
});

test('credit-note retries are idempotent and do not consume another number', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products
    (id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES ('retry-good', 'Retry good', 100, 'refunds', 'good', '2106', 0, 'PCS')`).run();
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at)
    VALUES ('retry-good', 1, 1, 100, 100, '2026-01-01 00:00:00')`).run();
  const saleRef = 'sale-for-credit-note-retry';
  assert.equal((await f.call('/sales', { method: 'POST', body: {
    client_ref: saleRef, total: 100, items: [{ id: 'retry-good', qty: 1 }],
  } })).status, 201);
  const saleLine = f.sqlite.prepare('SELECT id FROM sale_lines WHERE sale_ref = ?').get(saleRef);
  const body = { client_ref: 'credit-note-retry-1', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cash' };

  const first = await f.call('/credit-notes', { method: 'POST', body });
  assert.equal(first.status, 201);
  const firstBody = await first.json();
  const second = await f.call('/credit-notes', { method: 'POST', body });
  assert.equal(second.status, 200);
  assert.deepEqual(await second.json(), { ok: true, duplicate: true, credit_note_no: firstBody.credit_note_no });
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM credit_notes').get().n, 1);
  assert.equal(f.sqlite.prepare("SELECT last_no FROM invoice_series WHERE series = 'CN'").get().last_no, 1);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type = 'credit_note'").get().n, 1);
});

test('legacy credit-note retries compare saved header, lines, and voucher before returning duplicate', async t => {
  const f = fixture(t);
  const saleLines = await serviceSale(f, [40], 'legacy-credit-note-sale');
  const body = returnBody(saleLines[0].id, 'legacy-credit-note-ref', 'legacy-credit-note-sale');
  const first = await f.call('/credit-notes', { method: 'POST', body });
  assert.equal(first.status, 201);
  const created = await first.json();
  f.sqlite.prepare('UPDATE credit_notes SET request_fingerprint = NULL WHERE client_ref = ?').run(body.client_ref);

  const retry = await f.call('/credit-notes', { method: 'POST', body });
  assert.equal(retry.status, 200);
  assert.deepEqual(await retry.json(), { ok: true, duplicate: true, credit_note_no: created.credit_note_no });
  const changed = await f.call('/credit-notes', {
    method: 'POST', body: { ...body, refund_mode: 'bank' },
  });
  assert.equal(changed.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM credit_notes WHERE client_ref = ?').get(body.client_ref).n, 1);
});

test('credit-note retries are payload-bound and cross-company references stay isolated', async t => {
  const f = fixture(t);
  f.env.COMPANY_ID = 'credit-note-owner';
  const ownerLines = await serviceSale(f, [40], 'credit-note-owner-sale');
  const ownerBody = returnBody(ownerLines[0].id, 'shared-credit-note-ref', 'credit-note-owner-sale');
  const created = await f.call('/credit-notes', { method: 'POST', body: ownerBody });
  assert.equal(created.status, 201);
  const createdBody = await created.json();

  const retry = await f.call('/credit-notes', { method: 'POST', body: ownerBody });
  assert.equal(retry.status, 200);
  assert.deepEqual(await retry.json(), {
    ok: true, duplicate: true, credit_note_no: createdBody.credit_note_no,
  });
  const changedPayload = await f.call('/credit-notes', {
    method: 'POST', body: { ...ownerBody, refund_mode: 'bank' },
  });
  assert.equal(changedPayload.status, 409);
  const changedLines = await f.call('/credit-notes', {
    method: 'POST', body: { ...ownerBody, lines: [{ ...ownerBody.lines[0], qty: ownerBody.lines[0].qty + 1 }] },
  });
  assert.equal(changedLines.status, 409);

  f.env.COMPANY_ID = 'credit-note-other';
  assert.equal((await f.call('/admin/sales/credit-note-owner-sale')).status, 404);
  const otherLines = await serviceSale(f, [40], 'credit-note-other-sale');
  const crossCompanyRef = await f.call('/credit-notes', {
    method: 'POST',
    body: returnBody(otherLines[0].id, ownerBody.client_ref, 'credit-note-other-sale'),
  });
  assert.equal(crossCompanyRef.status, 409);
  const otherCreated = await f.call('/credit-notes', {
    method: 'POST',
    body: returnBody(otherLines[0].id, 'credit-note-other-ref', 'credit-note-other-sale'),
  });
  assert.equal(otherCreated.status, 201);
  const otherCreatedBody = await otherCreated.json();

  const notes = f.sqlite.prepare(`SELECT company_id, sale_ref, note_no FROM credit_notes
    WHERE client_ref IN (?, ?) ORDER BY company_id`).all(ownerBody.client_ref, 'credit-note-other-ref');
  assert.deepEqual(notes.map(row => ({ ...row })), [
    { company_id: 'credit-note-other', sale_ref: 'credit-note-other-sale', note_no: otherCreatedBody.credit_note_no },
    { company_id: 'credit-note-owner', sale_ref: 'credit-note-owner-sale', note_no: createdBody.credit_note_no },
  ]);
  const vouchers = f.sqlite.prepare(`SELECT company_id, ref FROM vouchers
    WHERE type = 'credit_note' AND ref IN (?, ?) ORDER BY company_id`).all(ownerBody.client_ref, 'credit-note-other-ref');
  assert.deepEqual(vouchers.map(row => ({ ...row })), [
    { company_id: 'credit-note-other', ref: 'credit-note-other-ref' },
    { company_id: 'credit-note-owner', ref: ownerBody.client_ref },
  ]);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM credit_notes').get().n, 2);
  assert.match(f.sqlite.prepare('SELECT request_fingerprint FROM credit_notes WHERE company_id = ? AND client_ref = ?')
    .get('credit-note-owner', ownerBody.client_ref).request_fingerprint, /^[0-9a-f]{64}$/);
  const report = await (await f.call('/reports/gstr1')).json();
  assert.equal(JSON.stringify(report).includes('credit-note-owner-sale'), false);
  assert.equal(JSON.stringify(report).includes('credit-note-owner'), false);
  assert.match(createdBody.credit_note_no, /^CN\//);
  assert.match(otherCreatedBody.credit_note_no, /^CN\//);
});

test('partial credit notes conserve invoice total, round-off, and FIFO cost', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products
    (id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES ('partial-good', 'Partial good', 100, 'refunds', 'good', '2106', 0, 'PCS')`).run();
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at)
    VALUES ('partial-good', 3, 3, 1000, 1000, '2026-01-01 00:00:00')`).run();
  const saleRef = 'sale-for-credit-note-partial';
  assert.equal((await f.call('/sales', { method: 'POST', body: {
    client_ref: saleRef, total: 300, items: [{ id: 'partial-good', qty: 3 }],
  } })).status, 201);
  const saleLine = f.sqlite.prepare('SELECT id FROM sale_lines WHERE sale_ref = ?').get(saleRef);
  const notes = [];
  for (const [i, client_ref] of ['credit-note-partial-1', 'credit-note-partial-2', 'credit-note-partial-3'].entries()) {
    const response = await f.call('/credit-notes', { method: 'POST', body: {
      client_ref, original_sale_ref: saleRef,
      lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cash',
    }});
    assert.equal(response.status, 201, `partial ${i + 1}`);
    const note = f.sqlite.prepare('SELECT total_paise, round_off_paise, cogs_reversed_paise FROM credit_notes WHERE client_ref = ?').get(client_ref);
    notes.push({ ...note });
  }
  assert.deepEqual(notes, [
    { total_paise: 100, round_off_paise: 0, cogs_reversed_paise: 333 },
    { total_paise: 100, round_off_paise: 0, cogs_reversed_paise: 334 },
    { total_paise: 100, round_off_paise: 0, cogs_reversed_paise: 333 },
  ]);
  const lot = f.sqlite.prepare('SELECT qty_remaining, cost_remaining_paise FROM stock_lots WHERE product_id = ?').get('partial-good');
  assert.deepEqual({ ...lot }, { qty_remaining: 3, cost_remaining_paise: 1000 });
  assert.equal(f.sqlite.prepare('SELECT COALESCE(SUM(total_paise), 0) AS total FROM credit_notes WHERE sale_ref = ?').get(saleRef).total, 300);
  assert.equal(f.sqlite.prepare('SELECT COALESCE(SUM(round_off_paise), 0) AS round_off FROM credit_notes WHERE sale_ref = ?').get(saleRef).round_off, 0);
  assert.equal(f.sqlite.prepare('SELECT qty_returnable, cost_returnable_paise FROM cogs_allocations').get().qty_returnable, 0);
  assert.equal(f.sqlite.prepare('SELECT cost_returnable_paise FROM cogs_allocations').get().cost_returnable_paise, 0);
});

test('a stale allocation aborts the complete credit-note batch', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products
    (id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES ('stale-good', 'Stale good', 100, 'refunds', 'good', '2106', 0, 'PCS')`).run();
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at)
    VALUES ('stale-good', 1, 1, 100, 100, '2026-01-01 00:00:00')`).run();
  const saleRef = 'sale-for-credit-note-stale';
  assert.equal((await f.call('/sales', { method: 'POST', body: {
    client_ref: saleRef, total: 100, items: [{ id: 'stale-good', qty: 1 }],
  } })).status, 201);
  const saleLine = f.sqlite.prepare('SELECT id FROM sale_lines WHERE sale_ref = ?').get(saleRef);
  const allocation = f.sqlite.prepare('SELECT id FROM cogs_allocations WHERE sale_line_id = ?').get(saleLine.id);
  const beforeLot = f.sqlite.prepare('SELECT qty_remaining, cost_remaining_paise FROM stock_lots WHERE product_id = ?').get('stale-good');
  f.setBeforeBatch(() => f.sqlite.prepare(
    'UPDATE cogs_allocations SET cost_returnable_paise = 99 WHERE id = ?'
  ).run(allocation.id));
  const response = await f.call('/credit-notes', { method: 'POST', body: {
    client_ref: 'credit-note-stale-1', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cash',
  }});
  assert.equal(response.status, 409);
  assert.deepEqual({ ...f.sqlite.prepare('SELECT qty_remaining, cost_remaining_paise FROM stock_lots WHERE product_id = ?').get('stale-good') }, { ...beforeLot });
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM credit_notes').get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type = 'credit_note'").get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT last_no FROM invoice_series WHERE series = 'CN'").get(), undefined);
});

test('unsafe stock modes are rejected before any note is written', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products
    (id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES ('mode-good', 'Mode good', 100, 'refunds', 'good', '2106', 0, 'PCS')`).run();
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at)
    VALUES ('mode-good', 1, 1, 100, 100, '2026-01-01 00:00:00')`).run();
  const saleRef = 'sale-for-credit-note-mode';
  assert.equal((await f.call('/sales', { method: 'POST', body: {
    client_ref: saleRef, total: 100, items: [{ id: 'mode-good', qty: 1 }],
  } })).status, 201);
  const saleLine = f.sqlite.prepare('SELECT id FROM sale_lines WHERE sale_ref = ?').get(saleRef);
  for (const [i, mode] of ['none', 'new_lot'].entries()) {
    const response = await f.call('/credit-notes', { method: 'POST', body: {
      client_ref: `credit-note-mode-${i}`, original_sale_ref: saleRef,
      lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cash',
      stock_return_mode: mode,
    }});
    assert.equal(response.status, 409, mode);
  }
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM credit_notes').get().n, 0);
});

test('over-return is rejected atomically and GST adjustment requires evidence then reverses invoice tax', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO products
    (id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES ('over-good', 'Over good', 100, 'refunds', 'good', '2106', 1800, 'PCS')`).run();
  f.sqlite.prepare(`INSERT INTO stock_lots
    (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at)
    VALUES ('over-good', 1, 1, 100, 100, '2026-01-01 00:00:00')`).run();
  const saleRef = 'sale-for-credit-note-over';
  assert.equal((await f.call('/sales', { method: 'POST', body: {
    client_ref: saleRef, total: 100, items: [{ id: 'over-good', qty: 1 }],
  } })).status, 201);
  const saleLine = f.sqlite.prepare('SELECT id FROM sale_lines WHERE sale_ref = ?').get(saleRef);
  const before = f.sqlite.prepare(`SELECT qty_returnable, taxable_returnable_paise
    FROM sale_lines WHERE id = ?`).get(saleLine.id);
  const response = await f.call('/credit-notes', { method: 'POST', body: {
    client_ref: 'credit-note-over-1', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 2 }], refund_mode: 'cash',
  }});
  assert.equal(response.status, 409);
  assert.deepEqual({ ...f.sqlite.prepare(`SELECT qty_returnable, taxable_returnable_paise
    FROM sale_lines WHERE id = ?`).get(saleLine.id) }, { ...before });
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM credit_notes').get().n, 0);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type = 'credit_note'").get().n, 0);

  const taxResponse = await f.call('/credit-notes', { method: 'POST', body: {
    client_ref: 'credit-note-tax-1', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cash', tax_adjusted: 1,
  }});
  assert.equal(taxResponse.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM credit_notes').get().n, 0);

  const adjusted = await f.call('/credit-notes', { method: 'POST', body: {
    client_ref: 'credit-note-tax-1', original_sale_ref: saleRef,
    lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cash', tax_adjusted: 1,
    tax_incidence_not_passed: true, recipient_itc_status: 'not_applicable',
    annual_return_not_filed: true,
  }});
  assert.equal(adjusted.status, 201, JSON.stringify(await adjusted.clone().json()));
  const saved = f.sqlite.prepare(`SELECT tax_adjusted, tax_incidence_not_passed, recipient_itc_status,
      annual_return_not_filed, annual_return_filed_on FROM credit_notes WHERE client_ref = ?`)
    .get('credit-note-tax-1');
  assert.deepEqual({ ...saved }, {
    tax_adjusted: 1, tax_incidence_not_passed: 1, recipient_itc_status: 'not_applicable',
    annual_return_not_filed: 1, annual_return_filed_on: null,
  });
  const adjustedTax = f.sqlite.prepare(`SELECT cgst_paise + sgst_paise + igst_paise AS tax
    FROM credit_notes WHERE client_ref = 'credit-note-tax-1'`).get().tax;
  assert.ok(adjustedTax > 0);
  assert.equal(f.sqlite.prepare(`SELECT SUM(debit_paise) AS debit FROM voucher_lines
    WHERE account_code IN ('2100','2110','2120')`).get().debit, adjustedTax);
  assert.equal(f.sqlite.prepare('SELECT SUM(debit_paise-credit_paise) AS net FROM voucher_lines').get().net, 0);
});

async function serviceSale(f, prices = [40, 40, 40], saleRef = 'service-refund-sale') {
  const companyId = f.env.COMPANY_ID ?? 'default';
  for (const [i, price] of prices.entries()) f.sqlite.prepare(`INSERT INTO products
    (id, company_id, name, price, category, kind, tax_code, gst_rate_bps, unit)
    VALUES (?, ?, ?, ?, 'refunds', 'service', '9983', 0, 'NA')`).run(`${saleRef}-svc${i}`, companyId, `Service ${i}`, price);
  assert.equal((await f.call('/sales', { method: 'POST', body: {
    client_ref: saleRef, total: 0,
    items: prices.map((_, i) => ({ id: `${saleRef}-svc${i}`, qty: 1 })),
  } })).status, 201);
  return f.sqlite.prepare('SELECT id FROM sale_lines WHERE sale_ref = ? ORDER BY id').all(saleRef);
}

function returnBody(id, ref = `return-${id}`, saleRef = 'service-refund-sale') {
  return { client_ref: ref, original_sale_ref: saleRef,
    lines: [{ sale_line_id: id, qty: 1 }], refund_mode: 'cash', tax_adjusted: 0,
    stock_return_mode: 'original_lot' };
}

test('admin detail exposes numeric return IDs and counters without changing till reprints', async t => {
  const f = fixture(t);
  const rows = await serviceSale(f);
  for (const token of [TOKEN, 'invalid']) {
    assert.equal((await f.call('/admin/sales/service-refund-sale', { token })).status, 401);
    assert.equal((await f.call('/credit-notes', { token, method: 'POST', body: returnBody(rows[0].id) })).status, 401);
  }
  const detail = await (await f.call('/admin/sales/service-refund-sale')).json();
  assert.equal(detail.sale.lines[0].sale_line_id, rows[0].id);
  assert.equal(detail.sale.lines[0].qty_returnable, 1);
  const till = await (await f.call('/sales/service-refund-sale', { token: TOKEN })).json();
  assert.equal('sale_line_id' in till.sale.lines[0], false);
  assert.equal('qty_returnable' in till.sale.lines[0], false);
  const other = fixture(t);
  assert.equal((await other.call('/admin/sales/service-refund-sale')).status, 404);
});

test('concurrent returns on different lines reject stale invoice snapshots and close exactly', async t => {
  const f = fixture(t);
  const rows = await serviceSale(f, [40, 40]);
  f.setBeforeBatch(async () => {
    assert.equal((await f.call('/credit-notes', { method: 'POST', body: returnBody(rows[1].id) })).status, 201);
  });
  const stale = await f.call('/credit-notes', { method: 'POST', body: returnBody(rows[0].id) });
  assert.equal(stale.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM credit_notes').get().n, 1);
  assert.equal((await f.call('/credit-notes', { method: 'POST', body: returnBody(rows[0].id) })).status, 201);
  assert.equal(f.sqlite.prepare('SELECT SUM(total_paise) total FROM credit_notes').get().total, 100);
  assert.equal(f.sqlite.prepare("SELECT last_no FROM invoice_series WHERE series='CN'").get().last_no, 2);
});

test('small partial returns cannot strand remaining quantities through repeated rounding', async t => {
  const f = fixture(t);
  const rows = await serviceSale(f, [60, 60, 60, 60]);
  for (const row of rows) assert.equal((await f.call('/credit-notes', {
    method: 'POST', body: returnBody(row.id),
  })).status, 201);
  const result = f.sqlite.prepare('SELECT SUM(total_paise) total, SUM(round_off_paise) rounding FROM credit_notes').get();
  assert.equal(result.total, 200);
  assert.equal(result.rounding, -40);
  assert.equal(f.sqlite.prepare('SELECT SUM(debit_paise-credit_paise) net FROM voucher_lines').get().net, 0);
});

test('refund dates accept the supply calendar day and reject normalized invalid dates', async t => {
  const f = fixture(t);
  const rows = await serviceSale(f);
  f.sqlite.prepare("UPDATE sales SET sold_at='2026-01-01 12:00:00' WHERE client_ref='service-refund-sale'").run();
  for (const date of ['2026-02-30', '', 'garbage', '2025-12-31']) {
    assert.equal((await f.call('/credit-notes', { method: 'POST', body: {
      ...returnBody(rows[0].id), note_date: date,
    } })).status, 400, date);
  }
  assert.equal((await f.call('/credit-notes', { method: 'POST', body: {
    ...returnBody(rows[0].id), note_date: '2026-01-01',
  } })).status, 201);
});

test('GST-adjusted return enforces registered-buyer ITC evidence and the earlier filing cutoff', async t => {
  const f = fixture(t);
  const rows = await serviceSale(f);
  f.sqlite.prepare(`UPDATE sales SET sold_at = '2025-04-01 12:00:00', customer_gstin = '29ABCDE1234F1Z5'
    WHERE client_ref = 'service-refund-sale'`).run();
  const evidence = {
    tax_adjusted: 1,
    tax_incidence_not_passed: true,
    recipient_itc_status: 'reversed',
    annual_return_not_filed: true,
  };
  const wrongBuyerEvidence = await f.call('/credit-notes', { method: 'POST', body: {
    ...returnBody(rows[0].id, 'registered-credit-note-bad-evidence'),
    ...evidence, recipient_itc_status: 'not_applicable', note_date: '2026-11-30',
  }});
  assert.equal(wrongBuyerEvidence.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM credit_notes').get().n, 0);

  const late = await f.call('/credit-notes', { method: 'POST', body: {
    ...returnBody(rows[0].id, 'registered-credit-note-late'), ...evidence, note_date: '2026-12-01',
  }});
  assert.equal(late.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM credit_notes').get().n, 0);

  const onDeadline = await f.call('/credit-notes', { method: 'POST', body: {
    ...returnBody(rows[0].id, 'registered-credit-note-on-deadline'), ...evidence, note_date: '2026-11-30',
  }});
  assert.equal(onDeadline.status, 201, JSON.stringify(await onDeadline.clone().json()));
});

test('registered recipient tax adjustment relies on ITC reversal evidence, not unregistered incidence proof', async t => {
  const f = fixture(t);
  const rows = await serviceSale(f);
  f.sqlite.prepare(`UPDATE sales SET sold_at = '2025-04-01 12:00:00', customer_gstin = '29ABCDE1234F1Z5'
    WHERE client_ref = 'service-refund-sale'`).run();
  const response = await f.call('/credit-notes', { method: 'POST', body: {
    ...returnBody(rows[0].id, 'registered-evidence-without-incidence-flag'),
    tax_adjusted: 1,
    tax_incidence_not_passed: false,
    recipient_itc_status: 'reversed',
    annual_return_not_filed: true,
    note_date: '2026-11-30',
  }});
  assert.equal(response.status, 201, JSON.stringify(await response.clone().json()));
});
