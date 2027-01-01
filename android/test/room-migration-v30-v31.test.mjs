import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 30 to 31 adds company-scoped immutable GRN receipt rows', () => {
  const start = source.indexOf('val MIGRATION_30_31');
  const end = source.indexOf('val MIGRATION_31_32', start);
  assert.ok(start >= 0 && end > start);
  assert.match(source, /LocalGrnEntity::class, LocalGrnLineEntity::class[\s\S]*version = 42/);
  assert.match(source, /MIGRATION_29_30, MIGRATION_30_31, MIGRATION_31_32, MIGRATION_32_33, MIGRATION_33_34, MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  assert.match(source, /purchaseOrderId: String\?/);
  assert.match(source, /overReceiptApproverUserId: Int\?/);
  assert.match(source, /costPending: Boolean = false/);
  const statements = [...source.slice(start, end).matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.ok(statements.length >= 7);
  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    db.exec(`CREATE TABLE local_fifo_lots (
      scope TEXT NOT NULL, lot_id INTEGER NOT NULL, product_id TEXT NOT NULL,
      qty_remaining_milli INTEGER NOT NULL, cost_remaining_paise INTEGER NOT NULL,
      PRIMARY KEY(scope, lot_id))`);
    db.exec("INSERT INTO local_fifo_lots VALUES ('company-a', 7, 'item-1', 1000, 100)");
    db.exec("INSERT INTO local_fifo_lots VALUES ('company-a', 8, 'item-2', 1000, 100)");
    for (const statement of statements) db.exec(statement);
    const lineColumns = db.prepare('PRAGMA table_info(local_grn_lines)').all().map(row => row.name);
    for (const column of ['purchase_order_id', 'purchase_order_line_no', 'source_document_ref',
      'owner_approval_reason', 'over_receipt_approver_user_id']) assert.ok(lineColumns.includes(column), column);
    assert.ok(db.prepare('PRAGMA table_info(local_fifo_lots)').all().some(row => row.name === 'cost_pending'));
    db.exec("INSERT INTO local_grns VALUES ('company-a', 'grn-1', 4, '2026-12-24', 'GRN/26-27/1', '{}', 100, 3, 1)");
    const lineInsert = (scope, lineNumber, lotId, quantityMilli, costSource, pending, poId = null, poLine = null, poPrice = null) =>
      db.prepare(`INSERT INTO local_grn_lines
        (scope, grn_client_ref, line_number, product_id, quantity_milli,
         unit_cost_paise, total_cost_paise, cost_source, cost_pending, lot_id,
         purchase_order_id, purchase_order_line_no, po_unit_price_paise)
        VALUES (?, 'grn-1', ?, 'item-1', ?, 100, 100, ?, ?, ?, ?, ?, ?)`)
        .run(scope, lineNumber, quantityMilli, costSource, pending, lotId, poId, poLine, poPrice);
    lineInsert('company-a', 0, 7, 1000, 'approved_po', 0, 'po-1', 1, 100);
    assert.throws(() => lineInsert('company-b', 0, 7, 1000, 'approved_po', 0, 'po-1', 1, 100));
    assert.throws(() => lineInsert('company-a', 1, 8, 1000, 'approved_po', 0, 'po-1', 1, 100), /GRN FIFO lot does not match/);
    assert.throws(() => lineInsert('company-a', 1, 7, 1000, 'approved_po', 0, 'po-1', 1, 100));
    assert.throws(() => lineInsert('company-a', 1, 7, -1, 'approved_po', 0, 'po-1', 1, 100));
    assert.throws(() => lineInsert('company-a', 1, 7, 1000, 'cost_pending', 1));
    assert.throws(() => lineInsert('company-a', 1, 7, 1000, 'approved_po', 0, 'po-1'));
    db.exec("INSERT INTO local_fifo_lots (scope, lot_id, product_id, qty_remaining_milli, cost_remaining_paise) VALUES ('company-a', 9, 'item-1', 1000, 100)");
    assert.throws(() => lineInsert('company-a', 1, 9, 1000, 'approved_po', 0), /CHECK constraint failed/);
    assert.throws(() => db.exec(`INSERT INTO local_grn_lines
      (scope, grn_client_ref, line_number, product_id, quantity_milli, unit_cost_paise,
       total_cost_paise, cost_source, cost_pending, lot_id, source_document_ref)
      VALUES ('company-a', 'grn-1', 1, 'item-1', 1000, 100, 100,
        'delivery_document', 0, 9, 'challan-1')`), /CHECK constraint failed/);
    assert.equal(db.prepare('SELECT cost_pending FROM local_fifo_lots WHERE scope = ?').get('company-a').cost_pending, 0);
    assert.throws(() => db.exec("UPDATE local_grns SET total_cost_paise = 1"), /posted GRN is immutable/);
    assert.throws(() => db.exec("DELETE FROM local_grn_lines"), /posted GRN line is immutable/);
  } finally {
    db.close();
  }
});
