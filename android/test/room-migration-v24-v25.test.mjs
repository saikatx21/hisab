import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const source = readFileSync(sourcePath, 'utf8');

test('Room 24 to 25 creates durable scoped stock adjustment sources with retry and history indexes', () => {
  const start = source.indexOf('val MIGRATION_24_25');
  const end = source.indexOf('val MIGRATION_25_26', start);
  assert.ok(start >= 0 && end > start, 'Room migration 24→25 must be present');
  const block = source.slice(start, end);
  assert.match(source, /@Database\([\s\S]*?version = 42/);
  assert.match(source, /MIGRATION_23_24, MIGRATION_24_25, MIGRATION_25_26, MIGRATION_26_27, MIGRATION_27_28, MIGRATION_28_29, MIGRATION_29_30, MIGRATION_30_31, MIGRATION_31_32, MIGRATION_32_33, MIGRATION_33_34, MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const create = block.match(/db\.execSQL\(\s*"""([\s\S]*?)"""\s*\)/);
  assert.ok(create, 'Room migration must create the stock adjustment source table');
  const statements = [create[1].trim(), ...[...block.slice(create.index + create[0].length)
    .matchAll(/db\.execSQL\(\s*"([^"]+)"\s*\)/g)].map(match => match[1])];

  const db = new DatabaseSync(':memory:');
  try {
    for (const statement of statements) db.exec(statement);
    const columns = db.prepare('PRAGMA table_info(local_stock_adjustments)').all().map(row => row.name);
    assert.deepEqual(columns, [
      'scope', 'client_ref', 'product_id', 'reason', 'qty_milli', 'txn_date', 'narration',
      'status', 'fifo_cost_paise', 'created_at_millis', 'actor_user_id',
    ]);
    const indexes = new Set(db.prepare('PRAGMA index_list(local_stock_adjustments)').all().map(row => row.name));
    assert.ok(indexes.has('index_local_stock_adjustments_scope_product_status_date'));
    assert.ok(indexes.has('index_local_stock_adjustments_scope_status_created_at_millis'));

    const insert = db.prepare(`INSERT INTO local_stock_adjustments
      (scope, client_ref, product_id, reason, qty_milli, txn_date, narration, status,
       fifo_cost_paise, created_at_millis, actor_user_id)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`);
    insert.run('company-a', 'adjust-1', 'item-1', 'shrinkage', 1500, '2026-12-20', 'count', 'pending', null, 10, 7);
    insert.run('company-b', 'adjust-1', 'item-1', 'shrinkage', 1500, '2026-12-20', 'count', 'pending', null, 10, 7);
    assert.equal(db.prepare('SELECT COUNT(*) AS count FROM local_stock_adjustments WHERE scope = ?').get('company-a').count, 1);
    assert.throws(() => insert.run('company-a', 'bad-reason', 'item-1', 'damage', 1000, '2026-12-20', '', 'pending', null, 11, 7), /CHECK constraint/);
    assert.throws(() => insert.run('company-a', 'bad-qty', 'item-1', 'shrinkage', 0, '2026-12-20', '', 'pending', null, 12, 7), /CHECK constraint/);
    assert.throws(() => insert.run('company-a', 'bad-status', 'item-1', 'shrinkage', 1000, '2026-12-20', '', 'posted', null, 13, 7), /CHECK constraint/);
    db.prepare("UPDATE local_stock_adjustments SET status = 'posted', fifo_cost_paise = 250 WHERE scope = ? AND client_ref = ?")
      .run('company-a', 'adjust-1');
    assert.equal(db.prepare("SELECT fifo_cost_paise FROM local_stock_adjustments WHERE scope = ? AND client_ref = ?")
      .get('company-a', 'adjust-1').fifo_cost_paise, 250);
    assert.throws(() => db.prepare("UPDATE local_stock_adjustments SET narration = 'rewritten' WHERE scope = ? AND client_ref = ?")
      .run('company-a', 'adjust-1'), /posted stock adjustment source is immutable/);
    assert.throws(() => db.prepare('DELETE FROM local_stock_adjustments WHERE scope = ? AND client_ref = ?')
      .run('company-a', 'adjust-1'), /posted stock adjustment source is immutable/);
  } finally {
    db.close();
  }
});
