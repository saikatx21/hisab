import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const source = readFileSync(sourcePath, 'utf8');

test('Room 27 to 28 preserves stock adjustment source and defaults rows to outbound', () => {
  const start = source.indexOf('val MIGRATION_27_28');
  const end = source.indexOf('val MIGRATION_28_29', start);
  assert.ok(start >= 0 && end > start, 'Room migration 27→28 must be present');
  const block = source.slice(start, end);
  assert.match(source, /LocalStockAdjustmentEntity::class[\s\S]*version = 31/);
  assert.match(source, /MIGRATION_26_27, MIGRATION_27_28, MIGRATION_28_29/);
  assert.match(source, /@ColumnInfo\(name = "direction", defaultValue = "'out'"\) val direction: String = "out"/);
  assert.match(source, /@ColumnInfo\(name = "input_cost_paise"\) val inputCostPaise: Long\? = null/);
  const statements = [...block.matchAll(/db\.execSQL\(\s*"([^"]+)"\s*\)/g)].map(match => match[1]);
  assert.equal(statements.length, 2);

  const db = new DatabaseSync(':memory:');
  try {
    db.exec(`CREATE TABLE local_stock_adjustments (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, product_id TEXT NOT NULL,
      reason TEXT NOT NULL, qty_milli INTEGER NOT NULL, txn_date TEXT NOT NULL,
      narration TEXT NOT NULL, status TEXT NOT NULL, fifo_cost_paise INTEGER,
      created_at_millis INTEGER NOT NULL, actor_user_id INTEGER NOT NULL,
      PRIMARY KEY(scope, client_ref)
    )`);
    db.prepare(`INSERT INTO local_stock_adjustments VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`)
      .run('company-a', 'out-1', 'item-1', 'shrinkage', 1250, '2026-12-20', 'count', 'posted', 375, 100, 7);
    for (const statement of statements) db.exec(statement);

    const columns = db.prepare('PRAGMA table_info(local_stock_adjustments)').all();
    assert.deepEqual(columns.map(row => row.name), [
      'scope', 'client_ref', 'product_id', 'reason', 'qty_milli', 'txn_date', 'narration',
      'status', 'fifo_cost_paise', 'created_at_millis', 'actor_user_id', 'direction', 'input_cost_paise',
    ]);
    const row = db.prepare('SELECT * FROM local_stock_adjustments WHERE scope = ? AND client_ref = ?')
      .get('company-a', 'out-1');
    assert.deepEqual({ ...row }, {
      scope: 'company-a', client_ref: 'out-1', product_id: 'item-1', reason: 'shrinkage',
      qty_milli: 1250, txn_date: '2026-12-20', narration: 'count', status: 'posted',
      fifo_cost_paise: 375, created_at_millis: 100, actor_user_id: 7, direction: 'out', input_cost_paise: null,
    });
  } finally {
    db.close();
  }
});
