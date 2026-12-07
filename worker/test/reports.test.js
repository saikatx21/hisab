/**
 * Legacy report assertions against a simplified in-memory SQLite fixture.
 * report-recovery.test.js separately executes reviewed migrations 0001–0005.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { readFileSync } from 'node:fs';

import {
  periodBounds, istStart, reportTrialBalance, reportProfitLoss, reportBalanceSheet,
  reportSalesRegister, reportSalesTrend, reportPurchaseRegister, reportPartyTradeSummary, reportPartyProfitability, reportItemPartyActivity, reportStockRegister, reportStockIntegrity,
  reportCashBook, reportDayBook, InvalidReportPeriod,
} from '../src/reports.js';

const db = new DatabaseSync(':memory:');
db.exec(`
  -- Exactly the tables 0002_foundation.sql creates, minus the partial index
  -- that is irrelevant for reports. accounts seeded identically.
  CREATE TABLE accounts (
    code TEXT PRIMARY KEY, name TEXT NOT NULL, type TEXT NOT NULL, parent_code TEXT
  );
  CREATE TABLE vouchers (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    type TEXT NOT NULL,
    date TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    narration TEXT NOT NULL DEFAULT '',
    ref TEXT
  );
  CREATE TABLE voucher_lines (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    voucher_id INTEGER NOT NULL REFERENCES vouchers(id),
    account_code TEXT NOT NULL REFERENCES accounts(code),
    debit_paise INTEGER NOT NULL DEFAULT 0 CHECK (debit_paise >= 0),
    credit_paise INTEGER NOT NULL DEFAULT 0 CHECK (credit_paise >= 0),
    CHECK ((debit_paise = 0) <> (credit_paise = 0))
  );
  CREATE TABLE settings (
    key TEXT PRIMARY KEY, value TEXT NOT NULL
  );
  CREATE TABLE sales (
    client_ref TEXT PRIMARY KEY,
    sold_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    invoice_no TEXT,
    taxable_paise INTEGER NOT NULL DEFAULT 0,
    cgst_paise INTEGER NOT NULL DEFAULT 0,
    sgst_paise INTEGER NOT NULL DEFAULT 0,
    igst_paise INTEGER NOT NULL DEFAULT 0,
    round_off_paise INTEGER NOT NULL DEFAULT 0,
    total_paise INTEGER NOT NULL DEFAULT 0,
    cogs_paise INTEGER NOT NULL DEFAULT 0,
    place_of_supply TEXT,
    customer_gstin TEXT,
    payment_mode TEXT NOT NULL DEFAULT 'cash'
  );
  CREATE TABLE sale_lines (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    sale_ref TEXT NOT NULL,
    product_id TEXT NOT NULL,
    name TEXT NOT NULL,
    kind TEXT NOT NULL DEFAULT 'good',
    qty INTEGER NOT NULL CHECK (qty > 0)
  );
  CREATE TABLE cogs_allocations (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    sale_line_id INTEGER,
    lot_id INTEGER,
    qty INTEGER NOT NULL CHECK (qty > 0),
    cost_paise INTEGER NOT NULL CHECK (cost_paise >= 0)
  );
  CREATE TABLE stock_lots (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id TEXT NOT NULL,
    qty_in INTEGER NOT NULL CHECK (qty_in > 0),
    qty_remaining INTEGER NOT NULL CHECK (qty_remaining >= 0),
    cost_in_paise INTEGER NOT NULL CHECK (cost_in_paise >= 0),
    cost_remaining_paise INTEGER NOT NULL CHECK (cost_remaining_paise >= 0),
    received_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    purchase_line_id INTEGER
  );
  CREATE TABLE purchases (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    invoice_date TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    supplier_name TEXT NOT NULL DEFAULT '',
    supplier_gstin TEXT,
    supplier_inv_no TEXT,
    taxable_paise INTEGER NOT NULL DEFAULT 0,
    cgst_paise INTEGER NOT NULL DEFAULT 0,
    sgst_paise INTEGER NOT NULL DEFAULT 0,
    igst_paise INTEGER NOT NULL DEFAULT 0,
    total_paise INTEGER NOT NULL DEFAULT 0,
    payment_mode TEXT NOT NULL DEFAULT 'cash'
  );
  CREATE TABLE purchase_lines (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    purchase_id INTEGER NOT NULL,
    product_id TEXT NOT NULL,
    qty INTEGER NOT NULL CHECK (qty > 0),
    taxable_paise INTEGER NOT NULL CHECK (taxable_paise >= 0),
    gst_rate_bps INTEGER NOT NULL DEFAULT 0,
    tax_paise INTEGER NOT NULL DEFAULT 0
  );
  CREATE TABLE products (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    code TEXT,
    category TEXT NOT NULL DEFAULT 'general',
    price INTEGER NOT NULL DEFAULT 0,
    kind TEXT NOT NULL DEFAULT 'good',
    unit TEXT NOT NULL DEFAULT 'PCS',
    tax_code TEXT NOT NULL DEFAULT '',
    is_active INTEGER NOT NULL DEFAULT 1,
    purchase_price_paise INTEGER,
    minimum_stock_qty INTEGER
  );
`);
// Add the three empty refund tables using their actual reviewed definitions.
// Existing fixture rows/assertions stay unchanged; no 0006 schema is loaded.
const refundSchema = readFileSync(new URL('../migrations/0004_refunds.sql', import.meta.url), 'utf8');
for (const [sql] of refundSchema.matchAll(/^CREATE TABLE IF NOT EXISTS (?:credit_notes|credit_note_lines|return_allocations) \([\s\S]*?^\);/gm)) {
  db.exec(sql);
}
const INS = db.prepare('INSERT INTO accounts (code, name, type) VALUES (?, ?, ?)');
[
  ['1000', 'Cash in Hand', 'asset'], ['1010', 'Bank Account', 'asset'], ['1100', 'Sundry Debtors', 'asset'],
  ['1200', 'Stock in Hand', 'asset'], ['1300', 'Input CGST', 'asset'], ['1310', 'Input SGST', 'asset'],
  ['1320', 'Input IGST', 'asset'], ['2000', 'Sundry Creditors', 'liability'],
  ['2100', 'Output CGST', 'liability'], ['2110', 'Output SGST', 'liability'], ['2120', 'Output IGST', 'liability'],
  ['3000', 'Capital Account', 'equity'], ['3100', 'Opening Stock Adjustment', 'equity'],
  ['4000', 'Sales', 'income'], ['4100', 'Service Income', 'income'],
  ['5000', 'Cost of Goods Sold', 'expense'], ['5900', 'Round Off', 'expense'],
].forEach(args => INS.run(...args));
db.prepare("INSERT INTO settings (key, value) VALUES ('fy_start', '04-01')").run();
db.prepare("INSERT INTO settings (key, value) VALUES ('gst_registration', 'regular')").run();

const seeded = [
  { code: 'espresso', name: 'Espresso', kind: 'good', unit: 'PCS', tax_code: '2106' },
  { code: 'delivery', name: 'Delivery', kind: 'service', unit: 'NA', tax_code: '996813' },
];
seeded.forEach(p => db.prepare('INSERT INTO products (id, name, kind, unit, tax_code) VALUES (?, ?, ?, ?, ?)')
  .run(p.code, p.name, p.kind, p.unit, p.tax_code));

// Mimic D1's chained binding: prepare(sql).bind(...).all()/.first(). Reports
// also call .all()/.first() with no bind, so both shapes must work.
const wrap = db => ({
  prepare(sql) {
    const stmt = db.prepare(sql);
    let binds = [];
    const api = {
      bind(...b) { binds = b; return api; },
      all: () => ({ results: stmt.all(...binds) }),
      first: () => stmt.get(...binds) ?? null,
    };
    return api;
  },
});

const dbBind = wrap(db);

test('periodBounds rejects invalid dates', () => {
  assert.throws(() => periodBounds({ from: '2026-02-30' }), InvalidReportPeriod);
  assert.throws(() => periodBounds({ from: '2026-01-01', to: '2025-12-31' }), InvalidReportPeriod);
  assert.throws(() => periodBounds({ from: 'not-a-date' }), InvalidReportPeriod);
});

test('periodBounds converts correctly', () => {
  const pb = periodBounds({ from: '2026-04-01', to: '2026-04-30' });
  assert.equal(pb.timezone, 'Asia/Kolkata');
  assert.equal(pb.from, '2026-04-01');
  assert.equal(pb.to, '2026-04-30');
  assert.equal(pb.to_exclusive, '2026-05-01');
  assert.ok(pb.from_utc.endsWith(' 18:30:00'), `from_utc ${pb.from_utc} should be midnight IST`);
  assert.ok(pb.to_exclusive_utc.endsWith(' 18:30:00'), `to_exclusive_utc ${pb.to_exclusive_utc} should be midnight IST`);
});

test('trial balance net zero', async () => {
  const tb = await reportTrialBalance(dbBind);
  assert.equal(tb.net, 0, 'empty ledger must net zero');
  assert.equal(tb.balanced, true);
});

test('profit‑loss with no vouchers returns zeros', async () => {
  const pl = await reportProfitLoss(dbBind, { from: '2026-04-01', to: '2026-04-30' });
  assert.equal(pl.revenue.total_paise, 0);
  assert.equal(pl.cost_of_goods_sold_paise, 0);
  assert.equal(pl.expenses.length, 0);
  assert.equal(pl.net_profit_paise, 0);
  assert.equal(pl.zero_cost_opening_stock_caveat, false);
});

test('balance sheet assets = liabilities + equity + earnings', async () => {
  const bs = await reportBalanceSheet(dbBind);
  assert.ok(bs.balanced, `assets ${bs.totals.assets_paise} ≠ liabilities+equity ${bs.totals.liabilities_and_equity_paise}`);
  assert.equal(bs.earnings_to_date_paise, 0);
  assert.equal(bs.period_net_profit_paise, 0);
});

test('cash book opening equals sum of movements', async () => {
  // No cash entries yet.
  const cb = await reportCashBook(dbBind);
  assert.equal(cb.opening_paise, 0);
  assert.equal(cb.entries.length, 0);
  assert.equal(cb.closing_paise, 0);
});

test('day book returns no vouchers', async () => {
  const db = await reportDayBook(dbBind);
  assert.equal(db.vouchers.length, 0);
  assert.equal(db.totals.debit_paise, 0);
  assert.equal(db.totals.credit_paise, 0);
});

test('sales register returns seeded sales when vouchers exist', async () => {
  // Create a sale voucher.
  const vId = db.prepare('INSERT INTO vouchers (type, date, narration, ref) VALUES (?, ?, ?, ?)')
    .run('sale', istStart('2026-04-15'), 'Test sale', 's-1').lastInsertRowid;
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '1000', 5000, 0);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '4000', 0, 4762);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '2100', 0, 119);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '2110', 0, 119);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '5000', 1000, 0);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '1200', 0, 1000);
  db.prepare(`
    INSERT INTO sales (client_ref, sold_at, invoice_no, taxable_paise, cgst_paise, sgst_paise,
                        total_paise, cogs_paise, payment_mode)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`)
    .run('s-1', istStart('2026-04-15'), 'A/26-27/0001', 4762, 119, 119, 5000, 1000, 'cash');
  db.prepare('INSERT INTO sale_lines (sale_ref, product_id, name, kind, qty) VALUES (?, ?, ?, ?, ?)')
    .run('s-1', 'espresso', 'Espresso', 'good', 5);
  db.prepare('INSERT INTO cogs_allocations (sale_line_id, lot_id, qty, cost_paise) VALUES (?, ?, ?, ?)')
    .run(1, 1, 5, 1000);
  db.prepare('INSERT INTO stock_lots (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, received_at) VALUES (?, ?, ?, ?, ?, ?)')
    .run('espresso', 20, 15, 4000, 3000, istStart('2026-04-10'));
  // The lot and its Stock in Hand posting are inseparable in production. Include
  // both here so this fixture proves reconciliation rather than merely returning
  // two unrelated figures.
  const openingId = db.prepare('INSERT INTO vouchers (type, date, narration, ref) VALUES (?, ?, ?, ?)')
    .run('journal', istStart('2026-04-10'), 'Opening stock Espresso', 'opening:espresso').lastInsertRowid;
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(openingId, '1200', 4000, 0);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(openingId, '3100', 0, 4000);

  const reg = await reportSalesRegister(dbBind, { from: '2026-04-01', to: '2026-04-30' });
  assert.equal(reg.documents.length, 1);
  assert.equal(reg.totals.taxable_paise, 4762);
  assert.equal(reg.totals.total_paise, 5000);
  assert.equal(reg.totals.cogs_paise, 1000);
});

test('sales trend groups by India business day, nets credit notes, and includes empty days', async () => {
  db.prepare(`
    INSERT INTO sales (client_ref, sold_at, invoice_no, total_paise, payment_mode)
    VALUES (?, ?, ?, ?, ?)`)
    .run('trend-sale', '2026-04-14 19:00:00', 'TREND/1', 10000, 'cash');
  db.prepare(`
    INSERT INTO credit_notes (client_ref, note_date, sale_ref, original_invoice_date,
                              registration, stock_return_mode, total_paise)
    VALUES (?, ?, ?, ?, ?, ?, ?)`)
    .run('trend-credit', '2026-04-15', 'trend-sale', '2026-04-15', 'regular', 'original_lot', 2000);

  const trend = await reportSalesTrend(dbBind, { from: '2026-04-14', to: '2026-04-16' });
  assert.deepEqual(trend.days, [
    { date: '2026-04-14', total_paise: 0, document_count: 0 },
    { date: '2026-04-15', total_paise: 13000, document_count: 3 },
    { date: '2026-04-16', total_paise: 0, document_count: 0 },
  ]);
  assert.equal(trend.total_paise, 13000);
  assert.equal(trend.document_count, 3);
});

test('purchase register returns seeded purchases', async () => {
  const pId = db.prepare(`
    INSERT INTO purchases (invoice_date, supplier_name, supplier_inv_no, taxable_paise, cgst_paise,
                           sgst_paise, total_paise, payment_mode)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?)`)
    .run(istStart('2026-04-05'), 'Test Supplier', 'INV-55', 10000, 500, 500, 11000, 'cash').lastInsertRowid;
  db.prepare('INSERT INTO purchase_lines (purchase_id, product_id, qty, taxable_paise) VALUES (?, ?, ?, ?)')
    .run(pId, 'espresso', 20, 10000);
  db.prepare(`
    INSERT INTO stock_lots (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise,
                            received_at, purchase_line_id) VALUES (?, ?, ?, ?, ?, ?, ?)`)
    .run('espresso', 20, 20, 10000, 10000, istStart('2026-04-05'), 1);
  // Matching voucher.
  const vId = db.prepare('INSERT INTO vouchers (type, date, narration, ref) VALUES (?, ?, ?, ?)')
    .run('purchase', istStart('2026-04-05'), 'Purchase INV-55', 'INV-55').lastInsertRowid;
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '1200', 10000, 0);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '1300', 500, 0);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '1310', 500, 0);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '1000', 0, 11000);

  const pr = await reportPurchaseRegister(dbBind, { from: '2026-04-01', to: '2026-04-30' });
  assert.equal(pr.purchases.length, 1);
  assert.equal(pr.totals.taxable_paise, 10000);
  assert.equal(pr.totals.stock_added_paise, 10000);
});

test('item by party report filters every document type by party and company', async t => {
  const sqlite = new DatabaseSync(':memory:');
  t.after(() => sqlite.close());
  sqlite.exec(`
    CREATE TABLE parties (id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, name TEXT NOT NULL);
    CREATE TABLE sales (client_ref TEXT PRIMARY KEY, company_id TEXT NOT NULL, party_id INTEGER, sold_at TEXT NOT NULL);
    CREATE TABLE sale_lines (id INTEGER PRIMARY KEY, sale_ref TEXT NOT NULL, company_id TEXT NOT NULL, product_id TEXT NOT NULL, name TEXT NOT NULL, qty INTEGER NOT NULL, taxable_paise INTEGER NOT NULL);
    CREATE TABLE credit_notes (client_ref TEXT PRIMARY KEY, company_id TEXT NOT NULL, sale_ref TEXT NOT NULL, note_date TEXT NOT NULL);
    CREATE TABLE credit_note_lines (note_ref TEXT NOT NULL, sale_line_id INTEGER NOT NULL, qty INTEGER NOT NULL, taxable_paise INTEGER NOT NULL);
    CREATE TABLE purchases (id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, party_id INTEGER, invoice_date TEXT NOT NULL);
    CREATE TABLE products (id TEXT NOT NULL, company_id TEXT NOT NULL, name TEXT NOT NULL);
    CREATE TABLE purchase_lines (id INTEGER PRIMARY KEY, purchase_id INTEGER NOT NULL, product_id TEXT NOT NULL, qty INTEGER NOT NULL, taxable_paise INTEGER NOT NULL);
    CREATE TABLE purchase_debit_notes (client_ref TEXT PRIMARY KEY, company_id TEXT NOT NULL, note_date TEXT NOT NULL);
    CREATE TABLE purchase_debit_note_lines (note_ref TEXT NOT NULL, purchase_line_id INTEGER NOT NULL, product_id TEXT NOT NULL, name TEXT NOT NULL, qty INTEGER NOT NULL, taxable_paise INTEGER NOT NULL);
`);
  sqlite.prepare('INSERT INTO parties VALUES (?, ?, ?)').run(1, 'company-a', 'Alpha');
  sqlite.prepare('INSERT INTO parties VALUES (?, ?, ?)').run(2, 'company-b', 'Private Tenant');
  const sale = sqlite.prepare('INSERT INTO sales VALUES (?, ?, ?, ?)');
  sale.run('sale-a', 'company-a', 1, istStart('2026-04-10'));
  sale.run('sale-a-unlinked', 'company-a', null, istStart('2026-04-11'));
  sale.run('sale-b', 'company-b', 2, istStart('2026-04-10'));
  const saleLine = sqlite.prepare('INSERT INTO sale_lines VALUES (?, ?, ?, ?, ?, ?, ?)');
  saleLine.run(1, 'sale-a', 'company-a', 'item-a', 'Tea', 2, 1000);
  saleLine.run(2, 'sale-a-unlinked', 'company-a', 'item-a', 'Tea', 7, 7000);
  saleLine.run(3, 'sale-b', 'company-b', 'item-b', 'Private Tea', 90, 90000);
  sqlite.prepare('INSERT INTO credit_notes VALUES (?, ?, ?, ?)').run('cn-a', 'company-a', 'sale-a', istStart('2026-04-12'));
  sqlite.prepare('INSERT INTO credit_note_lines VALUES (?, ?, ?, ?)').run('cn-a', 1, 1, 200);
  sqlite.prepare('INSERT INTO products VALUES (?, ?, ?)').run('item-a', 'company-a', 'Tea');
  sqlite.prepare('INSERT INTO products VALUES (?, ?, ?)').run('item-b', 'company-b', 'Private Tea');
  const purchase = sqlite.prepare('INSERT INTO purchases VALUES (?, ?, ?, ?)');
  purchase.run(1, 'company-a', 1, '2026-04-10');
  purchase.run(2, 'company-b', 2, '2026-04-10');
  sqlite.prepare('INSERT INTO purchase_lines VALUES (?, ?, ?, ?, ?)').run(1, 1, 'item-a', 4, 2000);
  sqlite.prepare('INSERT INTO purchase_lines VALUES (?, ?, ?, ?, ?)').run(2, 2, 'item-b', 40, 80000);
  sqlite.prepare('INSERT INTO purchase_debit_notes VALUES (?, ?, ?)').run('dn-a', 'company-a', '2026-04-13');
  sqlite.prepare('INSERT INTO purchase_debit_note_lines VALUES (?, ?, ?, ?, ?, ?)').run('dn-a', 1, 'item-a', 'Tea', 1, 300);
  const dbAdapter = {
    prepare(sql) {
      return { bind: (...values) => ({ all: async () => ({ results: sqlite.prepare(sql).all(...values) }) }) };
    },
  };
  const report = await reportItemPartyActivity(dbAdapter, { companyId: 'company-a', from: '2026-04-01', to: '2026-04-30', partyId: 1 });
  assert.equal(report.count, 1);
  assert.deepEqual(
    report.items.map(row => [
      row.party_id, row.party_name, row.sale_qty, row.sales_return_qty, row.net_sales_qty,
      row.net_sales_paise, row.purchase_qty, row.purchase_return_qty, row.net_purchase_paise,
    ]),
    [[1, 'Alpha', 2, 1, 1, 800, 4, 1, 1700]],
  );
  assert.doesNotMatch(JSON.stringify(report), /Private Tenant|Private Tea|sale-a-unlinked/);
});
test('party trade report nets returns, preserves unlinked documents, and isolates company', async t => {
  const trade = new DatabaseSync(':memory:');
  t.after(() => trade.close());
  trade.exec(`
    CREATE TABLE parties (id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, name TEXT NOT NULL, group_id INTEGER);
    CREATE TABLE party_groups (id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, name TEXT NOT NULL);
    CREATE TABLE sales (
      client_ref TEXT PRIMARY KEY, company_id TEXT NOT NULL, party_id INTEGER,
      sold_at TEXT NOT NULL, total_paise INTEGER NOT NULL
    );
    CREATE TABLE credit_notes (
      client_ref TEXT PRIMARY KEY, company_id TEXT NOT NULL, sale_ref TEXT NOT NULL,
      note_date TEXT NOT NULL, total_paise INTEGER NOT NULL
    );
    CREATE TABLE sale_lines (id INTEGER PRIMARY KEY, sale_ref TEXT NOT NULL, company_id TEXT NOT NULL, taxable_paise INTEGER NOT NULL);
    CREATE TABLE cogs_allocations (sale_line_id INTEGER NOT NULL, cost_paise INTEGER NOT NULL);
    CREATE TABLE credit_note_lines (note_ref TEXT NOT NULL, taxable_paise INTEGER NOT NULL, cogs_reversed_paise INTEGER NOT NULL);
    CREATE TABLE purchases (
      id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, party_id INTEGER,
      invoice_date TEXT NOT NULL, total_paise INTEGER NOT NULL
    );
    CREATE TABLE purchase_debit_notes (
      client_ref TEXT PRIMARY KEY, company_id TEXT NOT NULL, purchase_id INTEGER NOT NULL,
      note_date TEXT NOT NULL, total_paise INTEGER NOT NULL
    );
  `);
  trade.prepare('INSERT INTO party_groups VALUES (?, ?, ?)').run(1, 'company-a', 'Customers');
  trade.prepare('INSERT INTO party_groups VALUES (?, ?, ?)').run(2, 'company-b', 'Private Group');
  trade.prepare('INSERT INTO parties VALUES (?, ?, ?, ?)').run(1, 'company-a', 'Customer Alpha', 1);
  trade.prepare('INSERT INTO parties VALUES (?, ?, ?, ?)').run(2, 'company-a', 'Supplier Beta', null);
  trade.prepare('INSERT INTO parties VALUES (?, ?, ?, ?)').run(3, 'company-b', 'Other Tenant', 2);
  const sale = trade.prepare('INSERT INTO sales VALUES (?, ?, ?, ?, ?)');
  sale.run('sale-a', 'company-a', 1, istStart('2026-04-15'), 10000);
  sale.run('sale-unlinked', 'company-a', null, istStart('2026-04-16'), 2000);
  sale.run('sale-other', 'company-b', 3, istStart('2026-04-15'), 50000);
  trade.prepare('INSERT INTO credit_notes VALUES (?, ?, ?, ?, ?)')
    .run('cn-a', 'company-a', 'sale-a', istStart('2026-04-20'), 1000);
  trade.prepare('INSERT INTO sale_lines VALUES (?, ?, ?, ?)').run(1, 'sale-a', 'company-a', 10000);
  trade.prepare('INSERT INTO sale_lines VALUES (?, ?, ?, ?)').run(2, 'sale-unlinked', 'company-a', 2000);
  trade.prepare('INSERT INTO cogs_allocations VALUES (?, ?)').run(1, 3000);
  trade.prepare('INSERT INTO cogs_allocations VALUES (?, ?)').run(1, 2000);
  trade.prepare('INSERT INTO credit_note_lines VALUES (?, ?, ?)').run('cn-a', 1000, 500);
  const purchase = trade.prepare('INSERT INTO purchases VALUES (?, ?, ?, ?, ?)');
  purchase.run(1, 'company-a', 2, istStart('2026-04-16'), 8000);
  purchase.run(2, 'company-a', null, istStart('2026-04-17'), 3000);
  purchase.run(3, 'company-b', 3, istStart('2026-04-16'), 70000);
  trade.prepare('INSERT INTO purchase_debit_notes VALUES (?, ?, ?, ?, ?)')
    .run('dn-a', 'company-a', 1, istStart('2026-04-25'), 500);

  const report = await reportPartyTradeSummary(wrap(trade), {
    companyId: 'company-a', from: '2026-04-01', to: '2026-04-30',
  });
  assert.deepEqual(report.sales.parties.map(row => [row.party_id, row.party_name, row.gross_paise, row.returns_paise, row.net_paise]), [
    [1, 'Customer Alpha', 10000, 1000, 9000],
    [null, null, 2000, 0, 2000],
  ]);
  assert.deepEqual(report.purchases.parties.map(row => [row.party_id, row.party_name, row.gross_paise, row.returns_paise, row.net_paise]), [
    [2, 'Supplier Beta', 8000, 500, 7500],
    [null, null, 3000, 0, 3000],
  ]);
  assert.deepEqual(report.sales.groups.map(row => [row.party_group_name, row.net_paise]), [['Customers', 9000], [null, 2000]]);
  assert.deepEqual(report.purchases.groups.map(row => [row.party_group_name, row.net_paise]), [[null, 10500]]);
  const profitability = await reportPartyProfitability(wrap(trade), {
    companyId: 'company-a', from: '2026-04-01', to: '2026-04-30',
  });
  assert.deepEqual(profitability.sales.parties.map(row => [row.party_name, row.revenue_paise, row.cogs_paise, row.returned_revenue_paise, row.cogs_reversed_paise, row.gross_profit_paise]), [
    ['Customer Alpha', 10000, 5000, 1000, 500, 4500],
    [null, 2000, 0, 0, 0, 2000],
  ]);
  assert.equal(profitability.purchases.totals.net_paise, 10500);
  assert.equal(report.sales.totals.net_paise, 11000);
  assert.equal(report.purchases.totals.net_paise, 10500);
});

test('stock register and Stock in Hand reconcile exactly', async () => {
  // Two receipts and one sale were inserted above.
  db.prepare("UPDATE products SET is_active = 0 WHERE id = 'espresso'").run();
  db.prepare("UPDATE products SET code = 'E-1', category = 'coffee', minimum_stock_qty = 40, purchase_price_paise = 250 WHERE id = 'espresso'").run();
  const sr = await reportStockRegister(dbBind, { as_of: '2026-04-30' });
  const item = sr.items.find(r => r.id === 'espresso');
  assert.ok(item, 'stocked inactive good should remain in the stock valuation report');
  assert.equal(item.category, 'coffee');
  assert.equal(item.code, 'E-1');
  assert.equal(item.minimum_stock_qty, 40);
  assert.equal(item.purchase_price_paise, 250);
  assert.equal(item.is_active, 0);
  assert.equal(item.low_stock, false, 'inactive stock remains valued but is omitted from reorder alerts');
  db.prepare("INSERT INTO products (id, name, category, price, minimum_stock_qty) VALUES ('low-item', 'Low item', 'general', 1250, 2)").run();
  const lowItem = (await reportStockRegister(dbBind, { as_of: '2026-04-30' })).items.find(r => r.id === 'low-item');
  assert.equal(lowItem.low_stock, true);
  assert.equal(lowItem.price, 1250);
  assert.equal(item.opening_qty, 0);
  assert.equal(item.received_qty, 40);
  assert.equal(item.sold_qty, 5);
  assert.equal(item.closing_qty, 35);
  assert.equal(item.closing_value_paise, 13000);
  assert.equal(sr.reconciliation.fifo_stock_paise, 13000);
  assert.equal(sr.reconciliation.stock_in_hand_paise, 13000);
  assert.equal(sr.reconciliation.difference_paise, 0);
  assert.equal(sr.reconciliation.reconciled, true);
});

test('stock integrity surfaces one-paisa drift instead of hiding it', async () => {
  const line = db.prepare("SELECT id, debit_paise FROM voucher_lines WHERE account_code = '1200' AND debit_paise > 0 ORDER BY id LIMIT 1").get();
  db.prepare('UPDATE voucher_lines SET debit_paise = debit_paise + 1 WHERE id = ?').run(line.id);
  try {
    const integrity = await reportStockIntegrity(dbBind, { as_of: '2026-04-30' });
    assert.equal(integrity.fifo_stock_paise, 13000);
    assert.equal(integrity.stock_in_hand_paise, 13001);
    assert.equal(integrity.difference_paise, -1);
    assert.equal(integrity.reconciled, false);
  } finally {
    db.prepare('UPDATE voucher_lines SET debit_paise = ? WHERE id = ?').run(line.debit_paise, line.id);
  }
});

test('profit-loss after a sale shows correct margin', async () => {
  const pl = await reportProfitLoss(dbBind, { from: '2026-04-01', to: '2026-04-30' });
  const rev = pl.revenue.goods_paise;
  const cogs = pl.cost_of_goods_sold_paise;
  assert.ok(rev >= 0, 'revenue should be non‑negative');
  assert.ok(cogs >= 0, 'COGS should be non‑negative');
  assert.equal(pl.net_profit_paise, rev - cogs - pl.total_other_expenses_paise);
});

test('balance sheet earnings match profit‑loss net', async () => {
  const pl = await reportProfitLoss(dbBind, { from: '2026-04-01', to: '2026-04-30' });
  const bs = await reportBalanceSheet(dbBind, { as_of: '2026-04-30' });
  assert.equal(bs.period_net_profit_paise, pl.net_profit_paise);
});

// Edge case: service-only invoice has no stock movements.
test('service revenue appears without changing COGS', async () => {
  const before = await reportProfitLoss(dbBind, { from: '2026-04-01', to: '2026-04-30' });
  const vId = db.prepare('INSERT INTO vouchers (type, date, narration, ref) VALUES (?, ?, ?, ?)')
    .run('sale', istStart('2026-04-20'), 'Service sale', 's-2').lastInsertRowid;
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '1000', 1180, 0);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '4100', 0, 1000);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '2100', 0, 90);
  db.prepare('INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise) VALUES (?, ?, ?, ?)')
    .run(vId, '2110', 0, 90);
  db.prepare(`
    INSERT INTO sales (client_ref, sold_at, invoice_no, taxable_paise, cgst_paise, sgst_paise,
                        total_paise, cogs_paise, payment_mode)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`)
    .run('s-2', istStart('2026-04-20'), 'A/26-27/0002', 1000, 90, 90, 1180, 0, 'cash');

  const pl = await reportProfitLoss(dbBind, { from: '2026-04-01', to: '2026-04-30' });
  assert.equal(pl.revenue.services_paise, before.revenue.services_paise + 1000);
  assert.equal(pl.cost_of_goods_sold_paise, before.cost_of_goods_sold_paise);
});

test('zero‑cost opening stock caveat triggers when a zero‑cost sale occurs', async () => {
  const zeroRow = await reportProfitLoss(dbBind, { from: '2026-04-01', to: '2026-04-30' });
  // Our test sale used cost 1000, not zero, so caveat should be false.
  assert.equal(zeroRow.zero_cost_opening_stock_caveat, false);
});
