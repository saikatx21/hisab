import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 31 to 32 stores company-scoped purchase order source snapshots and lines', () => {
  const start = source.indexOf('val MIGRATION_31_32');
  const end = source.indexOf('val MIGRATION_32_33', start);
  assert.ok(start >= 0 && end > start, 'Room 31→32 migration must be registered before the database declaration');
  assert.match(source, /LocalPurchaseOrderEntity::class, LocalPurchaseOrderLineEntity::class[\s\S]*version = 42/);
  assert.match(source, /MIGRATION_30_31, MIGRATION_31_32, MIGRATION_32_33, MIGRATION_33_34, MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const statements = [...source.slice(start, end).matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.ok(statements.length >= 3, 'migration should create the source header, lines, and lookup index');
  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    for (const statement of statements) db.exec(statement);
    db.prepare(`INSERT INTO local_purchase_orders
      (scope, order_id, client_ref, supplier_id, order_date, document_kind, status, source_json, fetched_at_millis)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`).run(
      'company-a', 'po-1', 'po-ref-1', 4, '2026-12-26', 'order', 'open', '{}', 10,
    );
    const insertLine = (scope, lineNumber, quantityMilli = 1000, unitPricePaise = 1250) => db.prepare(`
      INSERT INTO local_purchase_order_lines
        (scope, order_id, line_number, product_id, product_name, unit, quantity_milli, unit_price_paise)
      VALUES (?, 'po-1', ?, 'item-1', 'Item one', 'pcs', ?, ?)
    `).run(scope, lineNumber, quantityMilli, unitPricePaise);
    insertLine('company-a', 1);
    assert.throws(() => insertLine('company-b', 2), /FOREIGN KEY constraint failed/);
    assert.throws(() => insertLine('company-a', 1), /UNIQUE constraint failed/);
    assert.throws(() => insertLine('company-a', 2, 0), /CHECK constraint failed/);
    assert.throws(() => insertLine('company-a', 2, 1000, -1), /CHECK constraint failed/);
    assert.throws(() => db.prepare(`INSERT INTO local_purchase_orders
      (scope, order_id, client_ref, supplier_id, order_date, document_kind, status, source_json, fetched_at_millis)
      VALUES ('company-a', 'po-2', 'po-ref-2', 4, '2026-12-26', 'order', 'draft', '{}', 10)`).run(), /CHECK constraint failed/);
    const stored = db.prepare('SELECT product_id, quantity_milli, unit_price_paise FROM local_purchase_order_lines WHERE scope = ? AND order_id = ?')
      .get('company-a', 'po-1');
    assert.equal(stored.product_id, 'item-1');
    assert.equal(stored.quantity_milli, 1000);
    assert.equal(stored.unit_price_paise, 1250);
  } finally {
    db.close();
  }
});
