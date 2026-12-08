import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import {
  InvalidReportPeriod, istStart, reportTrialBalance, reportProfitLoss, reportBalanceSheet,
  reportSalesRegister, reportSalesTrend, reportPurchaseRegister, reportBillWiseProfit, reportGstRateSummary, reportItemActivity, reportStockTransfers, reportStockRegister, reportStockIntegrity,
  reportCashBook, reportDayBook,
} from '../src/reports.js';

// Explicit allowlist: never load the unreviewed 0006 RBAC/audit draft.
const migrations = ['0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0025_core_catalog_company_scope.sql', '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql'];
function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  t.after(() => sqlite.close());
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const file of migrations) sqlite.exec(readFileSync(new URL(`../migrations/${file}`, import.meta.url), 'utf8'));
  sqlite.exec(`ALTER TABLE products ADD COLUMN purchase_price_paise INTEGER;
               ALTER TABLE products ADD COLUMN minimum_stock_qty INTEGER`);
  const db = { prepare(sql) {
    const stmt = sqlite.prepare(sql);
    let args = [];
    const query = {
      bind(...values) { args = values; return query; },
      all() { return { results: stmt.all(...args) }; },
      first() { return stmt.get(...args) ?? null; },
    };
    return query;
  } };
  const insert = (table, row) => sqlite.prepare(
    `INSERT INTO ${table} (${Object.keys(row).join(',')}) VALUES (${Object.keys(row).map(() => '?').join(',')})`
  ).run(...Object.values(row)).lastInsertRowid;
  const voucher = (date, lines, ref = null) => {
    assert.equal(lines.reduce((sum, [, debit, credit]) => sum + debit - credit, 0), 0);
    const id = insert('vouchers', { type: 'journal', date, ref });
    for (const [account_code, debit_paise, credit_paise] of lines)
      insert('voucher_lines', { voucher_id: id, account_code, debit_paise, credit_paise });
  };
  return { sqlite, db, insert, voucher };
}
const april = { from: '2026-04-01', to: '2026-04-30' };

function returnsFixture(t) {
  const f = fixture(t);
  f.sqlite.exec(`CREATE TABLE purchase_debit_notes (client_ref TEXT PRIMARY KEY, company_id TEXT, note_date TEXT NOT NULL);
    CREATE TABLE purchase_debit_note_lines (note_ref TEXT NOT NULL, product_id TEXT NOT NULL, name TEXT NOT NULL,
      qty INTEGER NOT NULL, taxable_paise INTEGER NOT NULL, stock_cost_paise INTEGER NOT NULL DEFAULT 0);`);
  const { insert, voucher } = f;
  insert('products', { id: 'report-good', name: 'Report good', price: 1000 });
  const purchase = insert('purchases', { invoice_date: istStart('2026-04-01'), taxable_paise: 900,
    igst_paise: 101, total_paise: 1001, payment_mode: 'credit' });
  const purchaseLine = insert('purchase_lines', { purchase_id: purchase, product_id: 'report-good', qty: 3, taxable_paise: 900 });
  // Non-creditable tax is part of carrying cost, not taxable value.
  const lot = insert('stock_lots', { product_id: 'report-good', qty_in: 3, qty_remaining: 1,
    cost_in_paise: 1001, cost_remaining_paise: 333, received_at: istStart('2026-04-01'), purchase_line_id: purchaseLine });
  voucher(istStart('2026-04-01'), [['1200', 1001, 0], ['2000', 0, 1001]], 'purchase');
  insert('sales', { client_ref: 'sale', total: 1800, items: '[]', sold_at: istStart('2026-04-02'),
    invoice_no: 'A/26-27/0001', taxable_paise: 1501, cgst_paise: 150, sgst_paise: 150,
    round_off_paise: -1, total_paise: 1800, cogs_paise: 1001, place_of_supply: '19', customer_gstin: 'snapshot', payment_mode: 'bank' });
  const saleLine = insert('sale_lines', { sale_ref: 'sale', product_id: 'report-good', name: 'Frozen name', qty: 3, price_paise: 600, taxable_paise: 1501, cogs_paise: 1001 });
  const allocation = insert('cogs_allocations', { sale_line_id: saleLine, lot_id: lot, qty: 3, cost_paise: 1001 });
  voucher(istStart('2026-04-02'), [['1010', 1800, 0], ['4000', 0, 1501], ['2100', 0, 150],
    ['2110', 0, 150], ['5900', 1, 0], ['5000', 1001, 0], ['1200', 0, 1001]], 'sale');
  const costs = [333, 334, 334];
  for (const [i, mode] of ['original_lot', 'new_lot', 'none'].entries()) {
    const ref = `note-${i}`;
    const date = istStart(`2026-04-0${i + 3}`);
    const taxable = i === 0 ? 501 : 500;
    const round = i === 0 ? -1 : 0;
    insert('credit_notes', { client_ref: ref, sale_ref: 'sale', note_no: `CN/26-27/000${i + 1}`, note_date: date,
      original_invoice_no: 'A/26-27/0001', original_invoice_date: istStart('2026-04-02'),
      registration: 'regular', place_of_supply: '19', customer_gstin: 'snapshot', customer_registered: 1,
      taxable_paise: taxable, cgst_paise: 50, sgst_paise: 50, round_off_paise: round, total_paise: 600,
      cogs_reversed_paise: costs[i], stock_return_mode: mode, tax_adjusted: i === 2 ? 0 : 1,
      gstr1_table: i === 2 ? 'none' : 'cdnr', refund_mode: 'cash' });
    const noteLine = insert('credit_note_lines', { note_ref: ref, sale_line_id: saleLine,
      product_id: 'report-good', name: 'Frozen name', qty: 1, taxable_paise: taxable,
      cogs_reversed_paise: costs[i] });
    // A return lot may retain its purchase provenance AND copied receipt date.
    const returnedLot = mode === 'new_lot' ? insert('stock_lots', { product_id: 'report-good', qty_in: 1,
      qty_remaining: 1, cost_in_paise: 334, cost_remaining_paise: 334,
      received_at: istStart('2026-04-01'), purchase_line_id: purchaseLine }) : mode === 'none' ? null : lot;
    insert('return_allocations', { credit_note_line_id: noteLine, cogs_allocation_id: allocation,
      lot_id: returnedLot, qty: 1, cost_paise: costs[i], mode });
    const lines = [['4000', taxable, 0], ['1000', 0, 600], ['5000', 0, costs[i]],
      [mode === 'none' ? '5100' : '1200', costs[i], 0]];
    if (round) lines.push(['5900', 0, -round]);
    if (i === 2) lines.push(['5910', 100, 0]);
    else lines.push(['2100', 50, 0], ['2110', 50, 0]);
    voucher(date, lines, ref);
  }
  return f;
}

test('GST rate summary groups saved sales tax, nets tax-adjusted credit notes, and isolates company', async t => {
  const { db, sqlite, insert } = returnsFixture(t);
  sqlite.prepare(`UPDATE sale_lines SET gst_rate_bps = 500, cgst_paise = 150, sgst_paise = 150, igst_paise = 0
    WHERE sale_ref = 'sale'`).run();
  sqlite.prepare(`UPDATE credit_note_lines SET gst_rate_bps = 500, cgst_paise = 50, sgst_paise = 50, igst_paise = 0`).run();
  insert('sales', { client_ref: 'other-company-sale', company_id: 'company-b', sold_at: istStart('2026-04-10'),
    invoice_no: 'B-1', total: 10620, items: '[]', taxable_paise: 9000, total_paise: 10620, cogs_paise: 0 });
  insert('sale_lines', { company_id: 'company-b', sale_ref: 'other-company-sale', product_id: 'report-good',
    name: 'Other tenant', qty: 1, price_paise: 9000, gst_rate_bps: 1800, taxable_paise: 9000,
    cgst_paise: 0, sgst_paise: 0, igst_paise: 1620 });
  insert('sales', { client_ref: 'sale-may', company_id: 'default', sold_at: istStart('2026-05-01'),
    invoice_no: 'A-2', total: 1180, items: '[]', taxable_paise: 1000, total_paise: 1180, cogs_paise: 0 });
  insert('sale_lines', { company_id: 'default', sale_ref: 'sale-may', product_id: 'report-good',
    name: 'Next period', qty: 1, price_paise: 1000, gst_rate_bps: 1800, taxable_paise: 1000,
    cgst_paise: 90, sgst_paise: 90, igst_paise: 0 });

  const report = await reportGstRateSummary(db, { companyId: 'default', ...april });
  assert.equal(report.scope, 'sales_and_tax_adjusted_credit_notes');
  assert.deepEqual(report.rates.map(row => [row.rate_bps, row.taxable_paise, row.cgst_paise,
    row.sgst_paise, row.igst_paise, row.sale_count, row.credit_note_count]), [
    [500, 500, 50, 50, 0, 1, 2],
  ]);
  assert.deepEqual(report.totals, {
    taxable_paise: 500,
    cgst_paise: 50,
    sgst_paise: 50,
    igst_paise: 0,
    total_tax_paise: 100,
    sale_count: 1,
    credit_note_count: 2,
  });
});

test('item activity report nets sale and purchase returns from saved line amounts', async t => {
  const { db, insert } = returnsFixture(t);
  const note = insert('purchase_debit_notes', {
    client_ref: 'purchase-return', company_id: 'default', note_date: istStart('2026-04-20'),
  });
  insert('purchase_debit_note_lines', {
    note_ref: 'purchase-return', product_id: 'report-good', name: 'Frozen purchase name',
    qty: 1, taxable_paise: 300, stock_cost_paise: 333,
  });
  const report = await reportItemActivity(db, april);
  const item = report.items.find(row => row.product_id === 'report-good');
  assert.equal(item.net_sales_qty, 0);
  assert.equal(item.net_sales_paise, 0);
  assert.equal(item.net_cogs_paise, 0);
  assert.equal(item.net_purchase_qty, 2);
  assert.equal(item.purchase_return_qty, 1);
  assert.equal(item.net_purchase_paise, 600);
  assert.equal(item.category, 'general');
});

test('stock transfer report shows item, locations, quantity and carried FIFO value', async t => {
  const { db, sqlite, insert } = returnsFixture(t);
  sqlite.exec(`CREATE TABLE locations (id TEXT PRIMARY KEY, company_id TEXT NOT NULL, name TEXT NOT NULL);
    CREATE TABLE stock_transfers (id INTEGER PRIMARY KEY, company_id TEXT NOT NULL,
      product_id TEXT NOT NULL, from_location_id TEXT NOT NULL, to_location_id TEXT NOT NULL,
      qty INTEGER NOT NULL, cost_paise INTEGER NOT NULL, txn_date TEXT NOT NULL,
      narration TEXT NOT NULL, client_ref TEXT NOT NULL);`);
  insert('locations', { id: 'north', company_id: 'default', name: 'North shop' });
  insert('locations', { id: 'south', company_id: 'default', name: 'South shop' });
  insert('stock_transfers', { id: 1, company_id: 'default', product_id: 'report-good',
    from_location_id: 'north', to_location_id: 'south', qty: 2, cost_paise: 667,
    txn_date: istStart('2026-04-18'), narration: 'Restock', client_ref: 'move-1' });
  const report = await reportStockTransfers(db, april);
  assert.equal(report.count, 1);
  assert.equal(report.transfers[0].product_name, 'Report good');
  assert.equal(report.transfers[0].from_location, 'North shop');
  assert.equal(report.transfers[0].to_location, 'South shop');
  assert.equal(report.transfers[0].qty, 2);
  assert.equal(report.transfers[0].cost_paise, 667);
});

test('trial balance calendar bounds exclude next IST midnight but raw legacy end stays inclusive', async t => {
  const { db, voucher } = fixture(t);
  for (const [date, value] of [['2026-03-31 18:29:59', 1], ['2026-03-31 18:30:00', 10],
    ['2026-04-01 18:29:59', 100], ['2026-04-01 18:30:00', 1000]])
    voucher(date, [['1000', value, 0], ['4000', 0, value]]);
  const report = await reportTrialBalance(db, { from: '2026-04-01', to: '2026-04-01' });
  assert.equal(report.totalDebit, 110);
  assert.equal(report.totalCredit, 110);
  assert.equal(report.net, 0);
  const legacy = await reportTrialBalance(db, { from: '2026-03-31 18:30:00', to: '2026-04-01 18:30:00' });
  assert.equal(legacy.totalDebit, 1110);
  assert.equal((await reportTrialBalance(db)).totalDebit, 1111);
  const iso = await reportTrialBalance(db, { from: '2026-04-01T00:00:00+05:30', to: '2026-04-01T18:30:00Z' });
  assert.equal(iso.totalDebit, 1110);
  const mixed = await reportTrialBalance(db, { from: '2026-03-31 18:30:00', to: '2026-04-01' });
  assert.equal(mixed.totalDebit, 110);
  await assert.rejects(reportTrialBalance(db, { from: '2026-04-02 00:00:00', to: '2026-04-01 00:00:00' }), InvalidReportPeriod);
});

test('trial balance rejects malformed dates rather than treating them as legacy timestamps', async t => {
  const { db } = fixture(t);
  for (const bad of ['', 'bad', '2026-02-30', '2026-04-01 25:00:00', '2026-02-30T00:00:00Z']) {
    await assert.rejects(reportTrialBalance(db, { from: bad, to: '2026-04-30' }), InvalidReportPeriod, bad);
    await assert.rejects(reportTrialBalance(db, { from: '2026-01-01', to: bad }), InvalidReportPeriod, bad);
  }
});

test('report defaults apply to omitted dates, never empty or malformed dates', async t => {
  const { db } = fixture(t);
  for (const report of [reportProfitLoss, reportSalesRegister, reportPurchaseRegister, reportCashBook, reportDayBook]) {
    assert.equal((await report(db, { to: april.to })).period.from, april.from);
    for (const bad of ['', 'bad', '2026-02-30', false, 0]) {
      await assert.rejects(report(db, { from: bad, to: april.to }), InvalidReportPeriod);
      await assert.rejects(report(db, { from: april.from, to: bad }), InvalidReportPeriod);
    }
  }
  await assert.rejects(reportBalanceSheet(db, { from: '', as_of: april.to }), InvalidReportPeriod);
  await assert.rejects(reportStockRegister(db, { from: '', as_of: april.to }), InvalidReportPeriod);
  await assert.rejects(reportStockIntegrity(db, { as_of: '' }), InvalidReportPeriod);
});

test('report default financial year reads the selected company settings', async t => {
  const { db, sqlite } = fixture(t);
  sqlite.prepare("INSERT OR REPLACE INTO settings (company_id, key, value) VALUES (?, 'fy_start', ?)")
    .run('company-b', '01-01');

  const companyB = await reportProfitLoss(db, { companyId: 'company-b', to: '2026-04-01' });
  assert.equal(companyB.period.from, '2026-01-01');

  const defaultCompany = await reportProfitLoss(db, { companyId: 'default', to: '2026-04-01' });
  assert.equal(defaultCompany.period.from, '2026-04-01');
});

test('all dated registers and ledger reports share the IST half-open interval', async t => {
  const { db, insert, voucher } = fixture(t);
  for (const [i, date] of ['2026-03-31 18:29:59', '2026-03-31 18:30:00', '2026-04-30 18:29:59', '2026-04-30 18:30:00'].entries()) {
    const value = 10 ** i;
    voucher(date, [['1000', value, 0], ['4000', 0, value]], `boundary-${i}`);
    insert('sales', { client_ref: `boundary-${i}`, sold_at: date, total: value, total_paise: value, items: '[]' });
    insert('purchases', { invoice_date: date, total_paise: value });
  }
  assert.equal((await reportProfitLoss(db, april)).net_profit_paise, 110);
  assert.equal((await reportSalesRegister(db, april)).totals.total_paise, 110);
  assert.equal((await reportPurchaseRegister(db, april)).totals.total_paise, 110);
  const cash = await reportCashBook(db, april);
  assert.equal(cash.opening_paise, 1);
  assert.equal(cash.closing_paise, 111);
  assert.equal(cash.entries.length, 2);
  assert.equal((await reportDayBook(db, april)).count, 2);
  const bs = await reportBalanceSheet(db, { ...april, as_of: april.to });
  assert.equal(bs.earnings_to_date_paise, 111);
  assert.equal(bs.period_net_profit_paise, 110);
});

test('balance sheet period earnings include income and expense accounts with zero closing balance', async t => {
  const { db, voucher } = fixture(t);
  voucher(istStart('2026-03-31'), [['1000', 700, 0], ['4000', 0, 1000], ['5900', 300, 0]]);
  voucher(istStart('2026-04-01'), [['1000', 0, 700], ['4000', 1000, 0], ['5900', 0, 300]]);
  const bs = await reportBalanceSheet(db, { from: april.from, as_of: april.to });
  assert.equal(bs.earnings_to_date_paise, 0);
  assert.equal(bs.period_net_profit_paise, -700);
  assert.equal(bs.period_net_profit_paise, (await reportProfitLoss(db, april)).net_profit_paise);
  assert.equal(bs.balanced, true);
});

test('sales register signs credit notes and separates commercial GST from GST-return adjustments', async t => {
  const { db, sqlite } = returnsFixture(t);
  sqlite.exec("UPDATE settings SET value = 'composition' WHERE key = 'gst_registration'");
  const report = await reportSalesRegister(db, april);
  assert.equal(report.count, 4);
  assert.deepEqual(report.documents.map(row => row.document_ref), ['sale', 'note-0', 'note-1', 'note-2']);
  const financial = report.documents[3];
  assert.equal(financial.taxable_paise, -500);
  assert.equal(financial.total_paise, -600);
  assert.equal(financial.cogs_paise, -334);
  assert.equal(financial.cgst_paise, -50);
  assert.equal(financial.gst_return_cgst_paise, 0);
  assert.equal(financial.gst_return_sgst_paise, 0);
  assert.equal(financial.gst_not_recoverable_paise, 100);
  assert.equal(financial.registration, 'regular');
  assert.equal(financial.gstr1_table, 'none');
  assert.equal(financial.refund_mode, 'cash');
  assert.equal(financial.original_invoice_no, 'A/26-27/0001');
  assert.equal(financial.sale_ref, 'sale');
  assert.equal(financial.customer_gstin, 'snapshot');
  assert.equal(report.documents[0].registration, null);
  assert.equal(report.documents[0].gstr1_table, null);
  assert.equal(report.documents[1].gstr1_table, 'cdnr');
  assert.equal(report.documents[1].gst_return_cgst_paise, -50);
  assert.equal(report.documents[1].round_off_paise, 1);
  assert.equal(report.totals.total_paise, 0);
  assert.equal(report.totals.taxable_paise, 0);
  assert.equal(report.totals.cgst_paise, 0);
  assert.equal(report.totals.gst_return_cgst_paise, 50);
  assert.equal(report.totals.gst_return_sgst_paise, 50);
  assert.equal(report.totals.cogs_paise, 0);
  assert.equal(report.totals.gst_not_recoverable_paise, 100);
  assert.equal((await reportSalesRegister(db, { from: '2026-04-05', to: '2026-04-05' })).count, 1);
});

test('bill-wise profit uses goods taxable values and saved FIFO cost, with credit notes on note dates', async t => {
  const { db, sqlite } = returnsFixture(t);
  sqlite.exec('CREATE TABLE parties (id INTEGER PRIMARY KEY, company_id TEXT, name TEXT); ALTER TABLE sales ADD COLUMN party_id INTEGER');
  const report = await reportBillWiseProfit(db, { ...april, companyId: 'default' });
  const sale = report.documents.find(row => row.document_ref === 'sale');
  const credit = report.documents.find(row => row.document_ref === 'note-0');
  assert.equal(sale.goods_taxable_paise, 1501);
  assert.equal(sale.cogs_paise, 1001);
  assert.equal(sale.gross_profit_paise, 500);
  assert.equal(credit.document_date, istStart('2026-04-03'));
  assert.equal(credit.goods_taxable_paise, -501);
  assert.equal(credit.cogs_paise, -333);
  assert.equal(credit.gross_profit_paise, -168);
  assert.equal(report.totals.gross_profit_paise, 0);
});

test('bill-wise profit is company-scoped and does not call service-only documents goods profit', async t => {
  const { db, sqlite, insert } = returnsFixture(t);
  sqlite.exec('CREATE TABLE parties (id INTEGER PRIMARY KEY, company_id TEXT, name TEXT); ALTER TABLE sales ADD COLUMN party_id INTEGER');
  insert('products', { id: 'other-company-good', company_id: 'other', name: 'Other good', kind: 'good', price: 100 });
  insert('sales', {
    client_ref: 'other-company-sale', company_id: 'other', total: 112, items: '[]',
    sold_at: istStart('2026-04-20'), invoice_no: 'OTHER/1', taxable_paise: 100,
    total_paise: 112, cogs_paise: 50,
  });
  insert('sale_lines', {
    company_id: 'other', sale_ref: 'other-company-sale', product_id: 'other-company-good',
    name: 'Other good', kind: 'good', qty: 1, price_paise: 100, taxable_paise: 100, cogs_paise: 50,
  });
  const defaultCompany = await reportBillWiseProfit(db, { ...april, companyId: 'default' });
  const otherCompany = await reportBillWiseProfit(db, { ...april, companyId: 'other' });
  assert.equal(defaultCompany.documents.some(row => row.document_ref === 'other-company-sale'), false);
  assert.equal(otherCompany.documents.length, 1);
  assert.equal(otherCompany.documents[0].gross_profit_paise, 50);
});

test('service credit notes with zero quantity affect revenue, not stock', async t => {
  const { db, insert, voucher } = returnsFixture(t);
  const date = istStart('2026-04-10');
  insert('sales', { client_ref: 'service', total: 2360, total_paise: 2360, items: '[]', sold_at: date,
    taxable_paise: 2000, cgst_paise: 180, sgst_paise: 180 });
  const line = insert('sale_lines', { sale_ref: 'service', product_id: 'delivery', kind: 'service',
    name: 'Frozen delivery', qty: 1, price_paise: 2360 });
  voucher(date, [['1000', 2360, 0], ['4100', 0, 2000], ['2100', 0, 180], ['2110', 0, 180]], 'service');
  insert('credit_notes', { client_ref: 'service-note', sale_ref: 'service', note_date: date,
    original_invoice_date: date, registration: 'regular', stock_return_mode: 'none',
    reason: 'deficient', taxable_paise: 123, total_paise: 123, gstr1_table: 'b2cs_net' });
  insert('credit_note_lines', { note_ref: 'service-note', sale_line_id: line, product_id: 'delivery',
    kind: 'service', name: 'Frozen delivery', qty: 0, taxable_paise: 123 });
  voucher(date, [['4100', 123, 0], ['1000', 0, 123]], 'service-note');
  const note = (await reportSalesRegister(db, april)).documents.find(row => row.document_ref === 'service-note');
  assert.equal(note.total_paise, -123);
  assert.equal(note.cogs_paise, 0);
  const pl = await reportProfitLoss(db, april);
  assert.equal(pl.revenue.services_paise, 1877);
  assert.equal(pl.net_profit_paise, 1443);
  const bs = await reportBalanceSheet(db, { as_of: april.to });
  assert.equal(bs.earnings_to_date_paise, pl.net_profit_paise);
  assert.equal(bs.balanced, true);
  const stock = await reportStockRegister(db, { as_of: april.to });
  assert.equal(stock.totals.closing_value_paise, 667);
  assert.equal(stock.items.some(row => row.id === 'delivery'), false);
  assert.equal(stock.reconciliation.reconciled, true);
});

test('stored IGST adjustments retain financial-note GST exposure without recalculating tax', async t => {
  const { db, sqlite } = returnsFixture(t);
  // Alternate document snapshots exercise IGST; this register never recalculates
  // values from rates or needs the test's independent ledger for document totals.
  sqlite.exec(`UPDATE sales SET igst_paise = cgst_paise + sgst_paise, cgst_paise = 0, sgst_paise = 0;
    UPDATE credit_notes SET igst_paise = cgst_paise + sgst_paise, cgst_paise = 0, sgst_paise = 0`);
  const report = await reportSalesRegister(db, april);
  assert.equal(report.totals.igst_paise, 0);
  assert.equal(report.totals.gst_return_igst_paise, 100);
  assert.equal(report.totals.gst_not_recoverable_paise, 100);
  assert.equal(report.documents[1].gst_return_igst_paise, -100);
  assert.equal(report.documents[3].igst_paise, -100);
  assert.equal(report.documents[3].gst_return_igst_paise, 0);
});

test('purchase register does not count copied purchase links on new return lots as receipts', async t => {
  const { db } = returnsFixture(t);
  const report = await reportPurchaseRegister(db, april);
  assert.equal(report.purchases[0].quantity_received, 3);
  assert.equal(report.purchases[0].stock_added_paise, 1001);
  assert.equal(report.totals.taxable_paise, 900);
});

for (const [day, qty, value] of [['01', 3, 1001], ['02', 0, 0], ['03', 1, 333], ['04', 2, 667], ['05', 2, 667]]) {
  test(`stock history at April ${day} attributes returns to note dates and reconciles account 1200`, async t => {
    const { db } = returnsFixture(t);
    const report = await reportStockRegister(db, { from: april.from, as_of: `2026-04-${day}` });
    const item = report.items.find(row => row.id === 'report-good');
    assert.equal(item.closing_qty, qty);
    assert.equal(item.closing_value_paise, value);
    assert.equal(report.reconciliation.fifo_stock_paise, value);
    assert.equal(report.reconciliation.stock_in_hand_paise, value);
    assert.equal(report.reconciliation.difference_paise, 0);
    assert.equal(report.reconciliation.reconciled, true);
  });
}

test('none return is an audit disposition with zero stock delta and integer paise totals', async t => {
  const { db, sqlite } = returnsFixture(t);
  const report = await reportStockRegister(db, { from: '2026-04-03', as_of: '2026-04-05' });
  const item = report.items.find(row => row.id === 'report-good');
  assert.equal(item.opening_qty, 0);
  assert.equal(item.received_qty, 0);
  assert.equal(item.returned_qty, 2);
  assert.equal(item.returned_value_paise, 667);
  assert.equal(item.written_off_qty, 1);
  assert.equal(item.written_off_value_paise, 334);
  const writtenOff = item.movements.find(row => row.event_type === 'return_written_off');
  assert.equal(writtenOff.qty_delta, 0);
  assert.equal(writtenOff.value_delta_paise, 0);
  assert.equal(writtenOff.occurred_at, istStart('2026-04-05'));
  assert.equal(report.totals.returned_value_paise, 667);
  assert.equal(report.totals.written_off_value_paise, 334);
  const pl = await reportProfitLoss(db, april);
  const bs = await reportBalanceSheet(db, { as_of: april.to });
  assert.equal(pl.cost_of_goods_sold_paise, 0);
  assert.equal(pl.net_profit_paise, -434);
  assert.equal(bs.earnings_to_date_paise, pl.net_profit_paise);
  assert.equal(bs.balanced, true);
  assert.equal((await reportTrialBalance(db, april)).net, 0);
  const cash = await reportCashBook(db, april);
  assert.equal(cash.totals.payments_paise, 1800);
  assert.equal(cash.closing_paise, -1800);
  const day = await reportDayBook(db, april);
  for (const row of day.vouchers) assert.equal(row.debit_paise, row.credit_paise);
  const direct = sqlite.prepare('SELECT SUM(cost_remaining_paise) AS value FROM stock_lots').get();
  assert.equal(direct.value, 667);
  const checkMoney = value => {
    if (!value || typeof value !== 'object') return;
    for (const [key, field] of Object.entries(value)) {
      if (key.endsWith('_paise') && field !== null) assert.equal(Number.isSafeInteger(field), true, key);
      else checkMoney(field);
    }
  };
  for (const value of [report, pl, bs, cash, day, await reportSalesRegister(db, april)]) checkMoney(value);
});

test('historical and current stock integrity surface a one-paisa drift without hiding either source', async t => {
  const { db, voucher } = returnsFixture(t);
  const current = await reportStockRegister(db);
  assert.equal(current.totals.closing_value_paise, 667);
  assert.ok(current.current_lots);
  assert.equal(current.reconciliation.reconciled, true);
  voucher(istStart('2026-04-06'), [['1200', 1, 0], ['3100', 0, 1]], 'drift');
  for (const options of [{ as_of: april.to }, {}]) {
    const report = await reportStockIntegrity(db, options);
    assert.equal(report.fifo_stock_paise, 667);
    assert.equal(report.stock_in_hand_paise, 668);
    assert.equal(report.difference_paise, -1);
    assert.equal(report.reconciled, false);
  }
});

test('sales trend filters both sales and credit notes to the requested company', async t => {
  const { db, insert } = fixture(t);
  insert('sales', {
    client_ref: 'trend-a', company_id: 'company-a', sold_at: istStart('2026-04-15'),
    items: '[]', total_paise: 1000, total: 10, payment_mode: 'cash',
  });
  insert('sales', {
    client_ref: 'trend-b', company_id: 'company-b', sold_at: istStart('2026-04-15'),
    items: '[]', total_paise: 9000, total: 90, payment_mode: 'cash',
  });
  insert('credit_notes', {
    client_ref: 'trend-a-credit', company_id: 'company-a', note_date: '2026-04-15',
    sale_ref: 'trend-a', original_invoice_date: '2026-04-15', registration: 'regular',
    stock_return_mode: 'original_lot', total_paise: 250,
  });
  insert('credit_notes', {
    client_ref: 'trend-b-credit', company_id: 'company-b', note_date: '2026-04-15',
    sale_ref: 'trend-b', original_invoice_date: '2026-04-15', registration: 'regular',
    stock_return_mode: 'original_lot', total_paise: 2000,
  });

  const trend = await reportSalesTrend(db, {
    from: '2026-04-15', to: '2026-04-15', companyId: 'company-a',
  });
  assert.deepEqual(trend.days, [{ date: '2026-04-15', total_paise: 750, document_count: 2 }]);
  assert.equal(trend.total_paise, 750);
});
