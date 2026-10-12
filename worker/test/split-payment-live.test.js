/**
 * Opt-in Phase 2 HTTP + real local D1 verification (spec §§2, 6, 8).
 * Run directly with Windows Node.js 22+ from worker/:
 *   $env:POS_API='http://127.0.0.1:8817'; $env:POS_TOKEN='test-token';
 *   $env:POS_ADMIN_TOKEN='admin-token-x'; node --test test/split-payment-live.test.js
 *
 * Setup: docs/local-phase2-verification.md (apply only 0001–0005 + 0007–0008).
 * This file never starts a server or applies migrations. SQL is read-only;
 * fixtures are created through the real admin API and retained for inspection.
 * Run alone: global counts/numbering snapshots require an otherwise idle DB.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const API = 'http://127.0.0.1:8817';
const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
const DATABASE = 'pos-local-phase2-verify';
const DUMMY_ID = '00000000-0000-0000-0000-000000000007';
const WORKER_PATH = fileURLToPath(new URL('../', import.meta.url));
const CONFIG_PATH = fileURLToPath(new URL('../../.cloud-verification/local-wrangler.jsonc', import.meta.url));
const PERSIST_PATH = fileURLToPath(new URL('../../.cloud-verification/local-d1', import.meta.url));
const WRANGLER_PATH = fileURLToPath(new URL('../node_modules/wrangler/bin/wrangler.js', import.meta.url));
const MIGRATIONS = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql', '0009_service_rate_cards.sql',
];

/** Fail closed before EVERY fetch/CLI query, including on credential overrides. */
function guardLocalTarget() {
  assert.ok(process.env.POS_API === API, `POS_API must be explicitly set to exactly ${API}`);
  assert.ok(process.env.POS_TOKEN === undefined || process.env.POS_TOKEN === TOKEN,
    'Only the fixed disposable till credential is permitted');
  assert.ok(process.env.POS_ADMIN_TOKEN === undefined || process.env.POS_ADMIN_TOKEN === ADMIN,
    'Only the fixed disposable admin credential is permitted');
  assert.equal(process.platform, 'win32', 'Use Windows Node.js 22+ with the installed Windows Wrangler dependencies');
  assert.ok(Number(process.versions.node.split('.')[0]) >= 22, 'Use Windows Node.js 22+');

  // This particular .jsonc file contains plain JSON. Do not fall back to the
  // normal Worker config, another binding, an environment or a remote DB.
  const config = JSON.parse(readFileSync(CONFIG_PATH, 'utf8'));
  assert.equal(config.name, 'pos-api-local-phase2-verify');
  assert.equal(config.main, '../worker/src/index.js');
  assert.ok(config.vars?.POS_TOKEN === TOKEN && config.vars?.POS_ADMIN_TOKEN === ADMIN,
    'Local config must contain only the expected test credentials for these bindings');
  assert.ok(Array.isArray(config.d1_databases) && config.d1_databases.length === 1,
    'Local config must have exactly one disposable D1 binding');
  const database = config.d1_databases[0];
  assert.equal(database.binding, 'DB');
  assert.equal(database.database_name, DATABASE);
  assert.equal(database.database_id, DUMMY_ID);
  assert.ok(database.remote === undefined || database.remote === false, 'Remote D1 is forbidden');
  assert.ok(database.preview_database_id === undefined || database.preview_database_id === DUMMY_ID,
    'A production preview binding is forbidden');
}

// Wrangler --command has no bind-parameter interface. Only UUIDs generated in
// this module can enter SQL literals; no API response or env-supplied SQL name
// is interpolated. Membership plus the strict alphabet makes quoting safe.
const generatedRefs = new Set();
const GENERATED_RE = /^(?:live-split-)?[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
function newRef(item = false) {
  const ref = `${item ? 'live-split-' : ''}${randomUUID()}`;
  assert.match(ref, GENERATED_RE);
  generatedRefs.add(ref);
  return ref;
}
function quoteGenerated(ref) {
  assert.ok(generatedRefs.has(ref), 'SQL literals must be internally generated test refs');
  assert.match(ref, GENERATED_RE);
  return `'${ref}'`;
}

/** Batch SELECTs in one local CLI invocation; each result must succeed. */
function readD1(statements) {
  guardLocalTarget();
  assert.ok(Array.isArray(statements) && statements.length > 0);
  for (const sql of statements) {
    assert.ok(typeof sql === 'string' && /^SELECT\b/i.test(sql.trim()) && !sql.includes(';'),
      'Only individual read-only SELECT statements are permitted');
  }
  const output = execFileSync(process.execPath, [
    WRANGLER_PATH, 'd1', 'execute', DATABASE, '--local',
    '--persist-to', PERSIST_PATH, '--config', CONFIG_PATH,
    '--command', statements.join(';\n'), '--json',
  ], {
    cwd: WORKER_PATH,
    env: { ...process.env, WRANGLER_SEND_METRICS: 'false', CI: 'true' },
    encoding: 'utf8',
    timeout: 60000,
  });
  const results = JSON.parse(output);
  assert.ok(Array.isArray(results), 'Expected Wrangler JSON result array');
  assert.equal(results.length, statements.length, 'Every SELECT must have a result');
  return results.map((result, index) => {
    assert.equal(result.success, true, `D1 SELECT ${index + 1} failed`);
    assert.ok(Array.isArray(result.results), `D1 SELECT ${index + 1} has no rows array`);
    return result.results;
  });
}

function integerColumns(rows, columns) {
  for (const row of rows) {
    for (const column of columns) {
      assert.ok(Number.isSafeInteger(row[column]), `${column} must be an integer JSON number`);
    }
  }
}

async function requestJson(path, expectedStatus, { method = 'GET', body, raw = false, admin = false } = {}) {
  guardLocalTarget();
  assert.ok(path.startsWith('/') && !path.startsWith('//') && !path.includes('\\'));
  const url = new URL(path, API);
  assert.equal(url.origin, API);
  const response = await fetch(url, {
    method,
    redirect: 'error', // A loopback redirect must never forward a request elsewhere.
    signal: AbortSignal.timeout(15000),
    headers: {
      Authorization: `Bearer ${admin ? ADMIN : TOKEN}`,
      'Content-Type': 'application/json',
    },
    body: body === undefined ? undefined : raw ? body : JSON.stringify(body),
  });
  const text = await response.text();
  assert.equal(response.status, expectedStatus, `${method} ${path}: ${text}`);
  return JSON.parse(text);
}

function verifyReviewedSchema() {
  const [migrations, deferredTables, settings] = readD1([
    'SELECT name FROM d1_migrations ORDER BY name',
    `SELECT name FROM sqlite_schema WHERE type = 'table'
       AND name IN ('users', 'roles', 'api_keys', 'sessions', 'audit_log') ORDER BY name`,
    "SELECT value FROM settings WHERE key = 'gst_registration'",
  ]);
  assert.deepEqual(migrations.map(row => row.name), MIGRATIONS,
    'Migration ledger must contain exactly the seven reviewed migrations');
  assert.deepEqual(deferredTables, [], 'Deferred auth/audit tables must not be installed');
  assert.deepEqual(settings, [{ value: 'regular' }], 'Expected the disposable regular-dealer fixture');
}

function snapshot(itemId, saleRef) {
  const item = quoteGenerated(itemId);
  const ref = quoteGenerated(saleRef);
  const [counts, stock, series, sequences, sales, payments, saleLines, cogs, vouchers, journal] = readD1([
    `SELECT
       (SELECT COUNT(*) FROM sales) AS sales_count,
       (SELECT COUNT(*) FROM sale_payments) AS payments_count,
       (SELECT COUNT(*) FROM sale_lines) AS sale_lines_count,
       (SELECT COUNT(*) FROM cogs_allocations) AS cogs_count,
       (SELECT COUNT(*) FROM vouchers) AS vouchers_count,
       (SELECT COUNT(*) FROM voucher_lines) AS voucher_lines_count,
       (SELECT COUNT(*) FROM stock_lots) AS stock_lots_count,
       (SELECT COUNT(*) FROM invoice_series) AS series_count,
       (SELECT COALESCE(SUM(last_no), 0) FROM invoice_series) AS invoice_number_sum,
       (SELECT COALESCE(MAX(last_no), 0) FROM invoice_series) AS invoice_number_max,
       (SELECT COALESCE(SUM(total_paise), 0) FROM sales) AS sales_total_paise,
       (SELECT COALESCE(SUM(amount_paise), 0) FROM sale_payments) AS payments_total_paise,
       (SELECT COALESCE(SUM(debit_paise), 0) FROM voucher_lines) AS debit_paise,
       (SELECT COALESCE(SUM(credit_paise), 0) FROM voucher_lines) AS credit_paise,
       (SELECT COALESCE(SUM(qty_remaining), 0) FROM stock_lots) AS stock_qty,
       (SELECT COALESCE(SUM(cost_remaining_paise), 0) FROM stock_lots) AS stock_cost_paise`,
    `SELECT * FROM stock_lots WHERE product_id = ${item} ORDER BY id`,
    'SELECT series, fy, last_no FROM invoice_series ORDER BY series, fy',
    'SELECT name, seq FROM sqlite_sequence ORDER BY name',
    `SELECT * FROM sales WHERE client_ref = ${ref}`,
    `SELECT * FROM sale_payments WHERE sale_ref = ${ref} ORDER BY payment_mode, id`,
    `SELECT * FROM sale_lines WHERE sale_ref = ${ref} ORDER BY id`,
    `SELECT ca.* FROM cogs_allocations ca JOIN sale_lines sl ON sl.id = ca.sale_line_id
       WHERE sl.sale_ref = ${ref} ORDER BY ca.id`,
    `SELECT * FROM vouchers WHERE type = 'sale' AND ref = ${ref} ORDER BY id`,
    `SELECT vl.* FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
       WHERE v.type = 'sale' AND v.ref = ${ref} ORDER BY vl.account_code, vl.id`,
  ]);
  assert.equal(counts.length, 1);
  integerColumns(counts, Object.keys(counts[0]));
  integerColumns(stock, ['id', 'qty_in', 'qty_remaining', 'cost_in_paise', 'cost_remaining_paise']);
  integerColumns(series, ['last_no']);
  integerColumns(sequences, ['seq']);
  integerColumns(sales, [
    'total', 'total_paise', 'taxable_paise', 'cgst_paise', 'sgst_paise',
    'igst_paise', 'round_off_paise', 'cogs_paise', 'total_mismatch',
  ]);
  integerColumns(payments, ['id', 'amount_paise']);
  integerColumns(saleLines, [
    'id', 'qty', 'price_paise', 'gst_rate_bps', 'taxable_paise', 'cgst_paise',
    'sgst_paise', 'igst_paise', 'cogs_paise', 'qty_returnable',
    'taxable_returnable_paise', 'cgst_returnable_paise', 'sgst_returnable_paise', 'igst_returnable_paise',
  ]);
  integerColumns(cogs, ['id', 'sale_line_id', 'lot_id', 'qty', 'cost_paise', 'qty_returnable', 'cost_returnable_paise']);
  integerColumns(vouchers, ['id']);
  integerColumns(journal, ['id', 'voucher_id', 'debit_paise', 'credit_paise']);
  return { counts: counts[0], stock, series, sequences, sales, payments, saleLines, cogs, vouchers, journal };
}

async function assertBooksBalance() {
  const [totals, unbalanced] = readD1([
    `SELECT COALESCE(SUM(debit_paise), 0) AS debits,
            COALESCE(SUM(credit_paise), 0) AS credits,
            COALESCE(SUM(debit_paise - credit_paise), 0) AS net FROM voucher_lines`,
    `SELECT v.id, COUNT(vl.id) AS lines,
            COALESCE(SUM(vl.debit_paise - vl.credit_paise), 0) AS net
       FROM vouchers v LEFT JOIN voucher_lines vl ON vl.voucher_id = v.id
      GROUP BY v.id HAVING COUNT(vl.id) = 0 OR SUM(vl.debit_paise - vl.credit_paise) <> 0
      ORDER BY v.id`,
  ]);
  assert.equal(totals.length, 1);
  integerColumns(totals, ['debits', 'credits', 'net']);
  assert.equal(totals[0].net, 0, 'Global D1 trial balance must net to zero');
  assert.equal(totals[0].debits, totals[0].credits);
  assert.deepEqual(unbalanced, [], 'Every voucher must have lines and balance individually');
  const tb = await requestJson('/reports/trial-balance', 200, { admin: true });
  integerColumns([tb], ['totalDebit', 'totalCredit', 'net']);
  assert.ok(Array.isArray(tb.accounts));
  integerColumns(tb.accounts, ['debit_paise', 'credit_paise', 'balance_paise']);
  assert.equal(tb.balanced, true);
  assert.equal(tb.net, 0);
  assert.equal(tb.totalDebit, totals[0].debits, 'HTTP report must match the inspected local D1');
  assert.equal(tb.totalCredit, totals[0].credits);
}

async function createFixture() {
  const id = newRef(true);
  const created = await requestJson('/items', 201, {
    method: 'POST', admin: true,
    body: {
      id, name: 'Live split-payment fixture', kind: 'good', price: 250,
      gst_rate_bps: 0, tax_code: '2106', unit: 'PCS', price_mode: 'inclusive',
    },
  });
  assert.deepEqual(created, { ok: true, id });
  const opening = await requestJson(`/items/${id}/opening-stock`, 201, {
    method: 'POST', admin: true, body: { qty: 8, cost_paise: 4000 },
  });
  assert.deepEqual(opening, { ok: true, id, qty: 8, cost_paise: 4000 });
  const item = quoteGenerated(id);
  const [stock, journal] = readD1([
    `SELECT qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, purchase_line_id
       FROM stock_lots WHERE product_id = ${item} ORDER BY id`,
    `SELECT vl.account_code, vl.debit_paise, vl.credit_paise
       FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
      WHERE v.type = 'journal' AND v.narration = 'Opening stock ' || ${item}
      ORDER BY vl.account_code, vl.id`,
  ]);
  assert.deepEqual(stock, [{
    qty_in: 8, qty_remaining: 8, cost_in_paise: 4000,
    cost_remaining_paise: 4000, purchase_line_id: null,
  }]);
  assert.deepEqual(journal, [
    { account_code: '1200', debit_paise: 4000, credit_paise: 0 },
    { account_code: '3100', debit_paise: 0, credit_paise: 4000 },
  ], 'Opening fixture must post Stock Dr / Opening Stock Adjustment Cr through the API');
  return id;
}

const saleBody = id => ({
  client_ref: newRef(), source: 'web', total: 500, items: [{ id, qty: 2 }],
});
const split = () => [
  { payment_mode: 'cash', amount_paise: 200 },
  { payment_mode: 'upi', amount_paise: 300 },
];

function assertNoSale(state) {
  for (const key of ['sales', 'payments', 'saleLines', 'cogs', 'vouchers', 'journal']) {
    assert.deepEqual(state[key], [], `Rejected/fresh ref must have no ${key}`);
  }
}

function assertPostedSale(before, after, body, mode, payments, journal) {
  assertNoSale(before);
  const changes = {
    sales_count: 1, payments_count: payments.length, sale_lines_count: 1,
    cogs_count: 1, vouchers_count: 1, voucher_lines_count: journal.length,
    stock_lots_count: 0, invoice_number_sum: 1, sales_total_paise: 500,
    payments_total_paise: payments.length ? 500 : 0,
    debit_paise: 1500, credit_paise: 1500, stock_qty: -2, stock_cost_paise: -1000,
  };
  for (const [key, change] of Object.entries(changes)) {
    assert.equal(after.counts[key], before.counts[key] + change, `Unexpected ${key} movement`);
  }
  assert.equal(before.stock.length, 1);
  assert.deepEqual(after.stock, [{ ...before.stock[0], qty_remaining: 6, cost_remaining_paise: 3000 }]);
  assert.equal(after.sales.length, 1);
  const sale = after.sales[0];
  assert.equal(sale.client_ref, body.client_ref);
  assert.equal(sale.source, 'web');
  assert.equal(sale.payment_mode, mode);
  assert.deepEqual([
    sale.total, sale.total_paise, sale.taxable_paise, sale.cgst_paise,
    sale.sgst_paise, sale.igst_paise, sale.round_off_paise, sale.cogs_paise, sale.total_mismatch,
  ], [500, 500, 500, 0, 0, 0, 0, 1000, 0]);
  assert.match(sale.invoice_no, /^[A-Za-z0-9/-]{1,5}\/\d{2}-\d{2}\/\d{4,}$/);
  assert.ok(sale.invoice_no.length <= 16);
  const previousNumber = row => before.series.find(old => old.series === row.series && old.fy === row.fy)?.last_no ?? 0;
  const advanced = after.series.filter(row => row.last_no !== previousNumber(row));
  assert.equal(advanced.length, 1, 'Only one financial-year/series counter may advance');
  assert.equal(advanced[0].last_no, previousNumber(advanced[0]) + 1);
  assert.equal(sale.invoice_no,
    `${advanced[0].series}/${advanced[0].fy}/${String(advanced[0].last_no).padStart(4, '0')}`);
  assert.deepEqual(after.payments.map(row => ({
    payment_mode: row.payment_mode, amount_paise: row.amount_paise,
  })), payments);
  assert.deepEqual(after.saleLines.map(row => [
    row.product_id, row.qty, row.price_paise, row.gst_rate_bps, row.taxable_paise,
    row.cgst_paise, row.sgst_paise, row.igst_paise, row.cogs_paise,
    row.qty_returnable, row.taxable_returnable_paise,
    row.cgst_returnable_paise, row.sgst_returnable_paise, row.igst_returnable_paise,
  ]), [[body.items[0].id, 2, 250, 0, 500, 0, 0, 0, 1000, 2, 500, 0, 0, 0]]);
  assert.deepEqual(after.cogs.map(row => [
    row.sale_line_id, row.lot_id, row.qty, row.cost_paise, row.qty_returnable, row.cost_returnable_paise,
  ]), [[after.saleLines[0].id, after.stock[0].id, 2, 1000, 2, 1000]]);
  assert.equal(after.vouchers.length, 1);
  assert.equal(after.vouchers[0].type, 'sale');
  assert.equal(after.vouchers[0].ref, body.client_ref);
  assert.ok(after.journal.every(row => row.voucher_id === after.vouchers[0].id));
  assert.deepEqual(after.journal.map(row => [row.account_code, row.debit_paise, row.credit_paise]), journal,
    'Assert the full journal, including revenue and both FIFO/COGS legs');
}

test('opt-in split-payment HTTP verification against disposable local D1', {
  skip: process.env.POS_API === undefined ? `Opt in with POS_API=${API} using Windows Node.js 22+` : false,
  concurrency: false,
  timeout: 900000,
}, async t => {
  guardLocalTarget();
  verifyReviewedSchema(); // No HTTP, especially no fixture write, before this gate.
  await assertBooksBalance();

  await t.test('cash 200 + UPI 300 posts once; retry preserves every stored row and number', async () => {
    const id = await createFixture();
    const body = { ...saleBody(id), payments: split() };
    const before = snapshot(id, body.client_ref);
    assert.deepEqual(await requestJson('/sales', 201, { method: 'POST', body }), { ok: true });
    const posted = snapshot(id, body.client_ref);
    assertPostedSale(before, posted, body, 'split', split(), [
      ['1000', 200, 0], ['1010', 300, 0], ['1200', 0, 1000],
      ['4000', 0, 500], ['5000', 1000, 0],
    ]);
    await assertBooksBalance();
    assert.deepEqual(await requestJson('/sales', 200, { method: 'POST', body }), { ok: true, duplicate: true });
    assert.deepEqual(snapshot(id, body.client_ref), posted,
      'Retry must preserve stock/cost, invoice series, SQLite sequences, all counts and exact sale/payment/journal rows');
    await assertBooksBalance();
  });

  await t.test('legacy bank settlement has no allocation rows and one Bank Dr 500', async () => {
    const id = await createFixture();
    const body = { ...saleBody(id), payment_mode: 'bank' };
    const before = snapshot(id, body.client_ref);
    assert.deepEqual(await requestJson('/sales', 201, { method: 'POST', body }), { ok: true });
    assertPostedSale(before, snapshot(id, body.client_ref), body, 'bank', [], [
      ['1010', 500, 0], ['1200', 0, 1000], ['4000', 0, 500], ['5000', 1000, 0],
    ]);
    await assertBooksBalance();
  });

  await t.test('malformed allocations, mismatched totals and overstock leave the database unchanged', async invalid => {
    const id = await createFixture();
    const bad = [
      { name: 'null payments', over: { payments: null }, error: /payments must contain/ },
      { name: 'non-array payments', over: { payments: {} }, error: /payments must contain/ },
      { name: 'empty payments', over: { payments: [] }, error: /payments must contain/ },
      { name: 'null allocation', over: { payments: [null] }, error: /payment_mode/ },
      { name: 'unknown mode', over: { payments: [{ payment_mode: 'cheque', amount_paise: 500 }] }, error: /payment_mode/ },
      { name: 'duplicate mode', over: { payments: [
        { payment_mode: 'cash', amount_paise: 200 }, { payment_mode: 'cash', amount_paise: 300 },
      ] }, error: /only once/ },
      ...[0, -1, 1.5, '500', Number.MAX_SAFE_INTEGER + 1].map(amount => ({
        name: `invalid amount ${JSON.stringify(amount)}`,
        over: { payments: [{ payment_mode: 'cash', amount_paise: amount }] },
        error: /positive safe integer/,
      })),
      { name: 'overflowing settlement sum', over: { payments: [
        { payment_mode: 'cash', amount_paise: Number.MAX_SAFE_INTEGER },
        { payment_mode: 'upi', amount_paise: 1 },
      ] }, error: /total is too large/ },
      { name: 'legacy mode combined with allocations', over: { payment_mode: 'bank', payments: split() }, error: /cannot be combined/ },
      { name: 'underpayment despite matching client total', over: { total: 499, payments: [
        { payment_mode: 'cash', amount_paise: 200 }, { payment_mode: 'upi', amount_paise: 299 },
      ] }, error: /server-computed sale total/, received: 499 },
      { name: 'overpayment', over: { payments: [
        { payment_mode: 'cash', amount_paise: 200 }, { payment_mode: 'upi', amount_paise: 301 },
      ] }, error: /server-computed sale total/, received: 501 },
      { name: 'malformed JSON', raw: true, error: /malformed json/ },
    ];
    for (const scenario of bad) {
      await invalid.test(scenario.name, async () => {
        const body = { ...saleBody(id), ...scenario.over };
        const before = snapshot(id, body.client_ref);
        assertNoSale(before);
        const result = await requestJson('/sales', 400, {
          method: 'POST', raw: scenario.raw,
          body: scenario.raw ? `{"client_ref":"${body.client_ref}","payments":` : body,
        });
        assert.match(result.error, scenario.error);
        if (scenario.received !== undefined) {
          integerColumns([result], ['expected_paise', 'received_paise']);
          assert.equal(result.expected_paise, 500);
          assert.equal(result.received_paise, scenario.received);
        }
        const after = snapshot(id, body.client_ref);
        assertNoSale(after);
        assert.deepEqual(after, before, `${scenario.name} changed sale/payment/ledger/stock/sequence state`);
        await assertBooksBalance();
      });
    }
    await invalid.test('overstock returns 409 with no effect', async () => {
      // Ten units cost the customer 2500 paise: a whole-rupee total, so the
      // payment check succeeds regardless of the existing rounding setting.
      const body = {
        ...saleBody(id), total: 2500, items: [{ id, qty: 10 }],
        payments: [
          { payment_mode: 'cash', amount_paise: 1000 }, { payment_mode: 'upi', amount_paise: 1500 },
        ],
      };
      const before = snapshot(id, body.client_ref);
      assertNoSale(before);
      const result = await requestJson('/sales', 409, { method: 'POST', body });
      assert.match(result.error, /insufficient stock/);
      assert.equal(result.product, id);
      integerColumns([result], ['available']);
      assert.equal(result.available, 8);
      const after = snapshot(id, body.client_ref);
      assertNoSale(after);
      assert.deepEqual(after, before, 'Overstock must not consume stock, post money or advance a number');
      await assertBooksBalance();
    });

    await invalid.test('linked supplier debit note removes exact stock/input tax and retries safely', async () => {
      await requestJson('/settings', 200, {
        method: 'PUT', admin: true,
        body: { gst_registration: 'regular', state_code: '19', round_off_enabled: false },
      });
      const id = newRef(true);
      await requestJson('/items', 201, {
        method: 'POST', admin: true,
        body: {
          id, name: 'Live debit-note fixture', kind: 'good', price: 500,
          gst_rate_bps: 1800, tax_code: '2106', unit: 'PCS', price_mode: 'exclusive',
        },
      });
      const supplierRef = newRef();
      await requestJson('/purchases', 201, {
        method: 'POST', admin: true,
        body: {
          supplier_name: 'Live supplier', supplier_inv_no: supplierRef,
          supplier_state: '19', payment_mode: 'credit',
          lines: [{ product_id: id, qty: 3, taxable_paise: 1000 }],
        },
      });
      const product = quoteGenerated(id);
      const supplier = quoteGenerated(supplierRef);
      const [purchaseRows] = readD1([
        `SELECT id FROM purchases WHERE supplier_inv_no = ${supplier} ORDER BY id DESC`,
      ]);
      assert.equal(purchaseRows.length, 1);
      const purchaseId = purchaseRows[0].id;
      const [lineRows] = readD1([
        `SELECT id FROM purchase_lines WHERE purchase_id = ${purchaseId} AND product_id = ${product} ORDER BY id DESC`,
      ]);
      assert.equal(lineRows.length, 1);
      const purchaseLineId = lineRows[0].id;
      const clientRef = newRef();
      const body = {
        client_ref: clientRef, original_purchase_id: purchaseId,
        lines: [{ purchase_line_id: purchaseLineId, qty: 1 }],
        reason: 'wrong_item', note_date: new Date().toISOString().slice(0, 10),
      };
      const result = await requestJson('/debit-notes', 201, { method: 'POST', admin: true, body });
      assert.match(result.debit_note_no, /^DN\/\d{2}-\d{2}\/\d{4}$/);
      const [note, lot, line, journal, counts] = readD1([
        `SELECT stock_cost_paise, cgst_paise, sgst_paise, igst_paise, total_paise
           FROM purchase_debit_notes WHERE client_ref = ${quoteGenerated(clientRef)}`,
        `SELECT qty_remaining, cost_remaining_paise FROM stock_lots
          WHERE purchase_line_id = ${purchaseLineId}`,
        `SELECT returnable_qty, stock_cost_returnable_paise FROM purchase_lines
          WHERE id = ${purchaseLineId}`,
        `SELECT vl.account_code, vl.debit_paise, vl.credit_paise
           FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
          WHERE v.type = 'debit_note' AND v.ref = ${quoteGenerated(clientRef)}
          ORDER BY vl.account_code`,
        `SELECT (SELECT COUNT(*) FROM purchase_debit_notes WHERE client_ref = ${quoteGenerated(clientRef)}) AS notes,
                (SELECT COUNT(*) FROM purchase_return_allocations pra
                   JOIN purchase_debit_note_lines pdl ON pdl.id = pra.debit_note_line_id
                  WHERE pdl.note_ref = ${quoteGenerated(clientRef)}) AS allocations`,
      ]);
      assert.deepEqual(note, [{ stock_cost_paise: 333, cgst_paise: 30,
        sgst_paise: 30, igst_paise: 0, total_paise: 393 }]);
      assert.deepEqual(lot, [{ qty_remaining: 2, cost_remaining_paise: 667 }]);
      assert.deepEqual(line, [{ returnable_qty: 2, stock_cost_returnable_paise: 667 }]);
      assert.deepEqual(journal, [
        { account_code: '1200', debit_paise: 0, credit_paise: 333 },
        { account_code: '1300', debit_paise: 0, credit_paise: 30 },
        { account_code: '1310', debit_paise: 0, credit_paise: 30 },
        { account_code: '2000', debit_paise: 393, credit_paise: 0 },
      ]);
      assert.deepEqual(counts, [{ notes: 1, allocations: 1 }]);
      assert.deepEqual(await requestJson('/debit-notes', 200, { method: 'POST', admin: true, body }), {
        ok: true, duplicate: true, debit_note_no: result.debit_note_no,
      });
      await assertBooksBalance();
    });
  });
});
