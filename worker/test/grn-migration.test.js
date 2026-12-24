import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { grnLotInsert } from '../src/fifo.js';

const migration = readFileSync(new URL('../migrations/0102_goods_receipt_notes.sql', import.meta.url), 'utf8');

function database() {
  const db = new DatabaseSync(':memory:');
  db.exec(`
    PRAGMA foreign_keys = ON;
    CREATE TABLE parties (id INTEGER PRIMARY KEY);
    CREATE TABLE products (id TEXT PRIMARY KEY);
    CREATE TABLE business_orders (
      id TEXT NOT NULL, company_id TEXT NOT NULL, order_type TEXT NOT NULL,
      status TEXT NOT NULL, PRIMARY KEY(company_id, id)
    );
    CREATE TABLE business_order_lines (
      company_id TEXT NOT NULL, order_id TEXT NOT NULL, line_no INTEGER NOT NULL,
      product_id TEXT NOT NULL, quantity_milli INTEGER NOT NULL, unit_price_paise INTEGER NOT NULL,
      PRIMARY KEY(order_id, line_no)
    );
    CREATE TABLE stock_lots (
      id INTEGER PRIMARY KEY AUTOINCREMENT, product_id TEXT NOT NULL,
      qty_in REAL NOT NULL, qty_remaining REAL NOT NULL,
      qty_in_milli INTEGER NOT NULL, qty_remaining_milli INTEGER NOT NULL,
      cost_in_paise INTEGER NOT NULL, cost_remaining_paise INTEGER NOT NULL,
      purchase_line_id INTEGER, received_at TEXT NOT NULL, company_id TEXT NOT NULL,
      location_id TEXT
    );
    INSERT INTO products VALUES ('tea');
    INSERT INTO parties VALUES (7);
    INSERT INTO stock_lots(product_id, qty_in, qty_remaining, qty_in_milli,
      qty_remaining_milli, cost_in_paise, cost_remaining_paise, received_at, company_id)
    VALUES ('tea', 2, 2, 2000, 2000, 500, 500, '2026-01-01 00:00:00', 'company-a');
  `);
  return db;
}

function d1(db) {
  return {
    prepare(sql) {
      return {
        bind: (...values) => ({ run: async () => db.prepare(sql).run(...values) }),
      };
    },
  };
}

test('0102 adds scoped immutable GRNs, source lines and safe stock-lot linkage', () => {
  const db = database();
  try {
    db.exec(migration);
    const columns = new Set(db.prepare('PRAGMA table_info(stock_lots)').all().map(column => column.name));
    assert.ok(columns.has('grn_line_id'));
    assert.ok(columns.has('cost_pending'));
    assert.equal(db.prepare('SELECT cost_pending FROM stock_lots').get().cost_pending, 0);

    db.prepare(`INSERT INTO goods_receipts
      (company_id, client_ref, business_date, supplier_name, request_fingerprint, total_cost_paise)
      VALUES (?, ?, ?, ?, ?, ?)`)
      .run('company-a', 'grn-1', '2026-01-02', 'Tea Co', '{}', 500);
    const receiptId = db.prepare('SELECT id FROM goods_receipts').get().id;
    db.prepare(`INSERT INTO goods_receipt_lines
      (company_id, goods_receipt_id, line_no, product_id, quantity_milli,
       unit_cost_paise, cost_paise, cost_source, estimated, cost_status)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`)
      .run('company-a', receiptId, 1, 'tea', 1000, 500, 500, 'approved_po', 0, 'ready');
    const lineId = db.prepare('SELECT id FROM goods_receipt_lines').get().id;
    db.prepare('UPDATE stock_lots SET grn_line_id = ? WHERE id = 1').run(lineId);
    assert.equal(db.prepare('SELECT grn_line_id FROM stock_lots').get().grn_line_id, lineId);

    assert.throws(() => db.prepare(`INSERT INTO goods_receipt_lines
      (company_id, goods_receipt_id, line_no, product_id, quantity_milli,
       unit_cost_paise, cost_paise, cost_source, estimated, cost_status)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`)
      .run('company-a', receiptId, 2, 'tea', 1000, -1, 0, 'cost_pending', 0, 'ready'));
    assert.throws(() => db.prepare('UPDATE goods_receipt_lines SET cost_paise = 1 WHERE id = ?').run(lineId), /immutable/);
    assert.throws(() => db.prepare('DELETE FROM goods_receipts WHERE id = ?').run(receiptId), /immutable/);
    assert.throws(() => db.prepare(`INSERT INTO stock_lots
      (product_id, qty_in, qty_remaining, qty_in_milli, qty_remaining_milli,
       cost_in_paise, cost_remaining_paise, received_at, company_id, grn_line_id, cost_pending)
      VALUES ('tea', 1, 1, 1000, 1000, 500, 500, '2026-01-03 00:00:00', 'company-b', ?, 0)`)
      .run(lineId), /must belong to its company/);
    assert.throws(() => db.prepare(`INSERT INTO stock_lots
      (product_id, qty_in, qty_remaining, qty_in_milli, qty_remaining_milli,
       cost_in_paise, cost_remaining_paise, received_at, company_id, cost_pending)
      VALUES ('tea', 1, 1, 1000, 1000, 0, 0, '2026-01-03 00:00:00', 'company-a', 1)`)
      .run(), /requires a GRN source/);
  } finally {
    db.close();
  }
});

test('0102 scopes idempotency references by company and constrains cost source state', () => {
  const db = database();
  try {
    db.exec(migration);
    const insert = db.prepare(`INSERT INTO goods_receipts
      (company_id, client_ref, business_date, supplier_name, request_fingerprint, total_cost_paise)
      VALUES (?, ?, ?, ?, ?, ?)`);
    insert.run('company-a', 'same-ref', '2026-01-02', 'Tea Co', '{}', 0);
    insert.run('company-b', 'same-ref', '2026-01-02', 'Tea Co', '{}', 0);
    assert.equal(db.prepare('SELECT COUNT(*) AS n FROM goods_receipts WHERE client_ref = ?').get('same-ref').n, 2);
    assert.throws(() => insert.run('company-a', 'same-ref', '2026-01-02', 'Tea Co', '{}', 0));

    const receiptId = db.prepare("SELECT id FROM goods_receipts WHERE company_id = 'company-a'").get().id;
    assert.throws(() => db.prepare(`INSERT INTO goods_receipt_lines
      (company_id, goods_receipt_id, line_no, product_id, quantity_milli,
       unit_cost_paise, cost_paise, cost_source, estimated, cost_status)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`)
      .run('company-a', receiptId, 1, 'tea', 1000, 0, 0, 'unknown', 0, 'ready'));
    assert.throws(() => db.prepare(`INSERT INTO goods_receipt_lines
      (company_id, goods_receipt_id, line_no, product_id, quantity_milli,
       unit_cost_paise, cost_paise, cost_source, estimated, cost_status)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`)
      .run('company-b', receiptId, 1, 'tea', 1000, 0, 0, 'cost_pending', 0, 'cost_pending'));
  } finally {
    db.close();
  }
});

test('GRN FIFO lot insert links the source atomically and preserves pending sale fence', async () => {
  const db = database();
  try {
    db.exec(migration);
    db.prepare(`INSERT INTO goods_receipts
      (company_id, client_ref, business_date, supplier_name, request_fingerprint, total_cost_paise)
      VALUES ('company-a', 'grn-lots', '2026-01-02', 'Tea Co', '{}', 500)`)
      .run();
    const receiptId = db.prepare('SELECT id FROM goods_receipts').get().id;
    const insertLine = db.prepare(`INSERT INTO goods_receipt_lines
      (company_id, goods_receipt_id, line_no, product_id, quantity_milli,
       unit_cost_paise, cost_paise, cost_source, estimated, cost_status, allow_pending_sale)
      VALUES ('company-a', ?, ?, 'tea', 1000, ?, ?, ?, ?, ?, ?)`);
    insertLine.run(receiptId, 1, 500, 500, 'delivery_document', 0, 'ready', 0);
    insertLine.run(receiptId, 2, 0, 0, 'cost_pending', 0, 'cost_pending', 0);

    await grnLotInsert(d1(db), {
      productId: 'tea', qtyMilli: 1000, costPaise: 500,
      receivedAt: '2026-01-02 00:00:00', companyId: 'company-a', locationId: 'main',
      goodsReceiptClientRef: 'grn-lots', lineNo: 1,
    }).run();
    await grnLotInsert(d1(db), {
      productId: 'tea', qtyMilli: 1000, costPaise: 0,
      receivedAt: '2026-01-02 00:00:00', companyId: 'company-a', locationId: 'main',
      goodsReceiptClientRef: 'grn-lots', lineNo: 2, costPending: true,
    }).run();
    const linked = db.prepare('SELECT grn_line_id, cost_pending FROM stock_lots WHERE grn_line_id IS NOT NULL ORDER BY id').all()
      .map(row => ({ grn_line_id: row.grn_line_id, cost_pending: row.cost_pending }));
    assert.deepEqual(linked, [
      { grn_line_id: 1, cost_pending: 0 },
      { grn_line_id: 2, cost_pending: 1 },
    ]);
  } finally {
    db.close();
  }
});
