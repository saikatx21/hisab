import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const source = readFileSync(sourcePath, 'utf8');

test('Room 29 to 30 adds immutable company-scoped supplier split payment rows', () => {
  const start = source.indexOf('val MIGRATION_29_30');
  const end = source.indexOf('val MIGRATION_30_31', start);
  assert.ok(start >= 0 && end > start, 'Room migration 29→30 must be present');
  const block = source.slice(start, end);
  assert.match(source, /LocalSupplierAdvanceSettlementEntity::class[\s\S]*version = 31/);
  assert.match(source, /MIGRATION_28_29, MIGRATION_29_30/);
  const statements = [...block.matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.ok(statements.length >= 5, 'migration must create settlement storage, index, and guards');

  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    db.exec(`CREATE TABLE local_supplier_advance_payments (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, party_id INTEGER NOT NULL,
      amount_paise INTEGER NOT NULL CHECK(amount_paise > 0), mode TEXT NOT NULL,
      txn_date TEXT NOT NULL, PRIMARY KEY(scope, client_ref)
    )`);
    db.prepare('INSERT INTO local_supplier_advance_payments VALUES (?, ?, ?, ?, ?, ?)')
      .run('company-a', 'single-1', 19, 7000, 'cash', '2026-12-20');
    db.prepare('INSERT INTO local_supplier_advance_payments VALUES (?, ?, ?, ?, ?, ?)')
      .run('company-a', 'split-1', 19, 10000, 'split', '2026-12-21');
    db.prepare('INSERT INTO local_supplier_advance_payments VALUES (?, ?, ?, ?, ?, ?)')
      .run('company-b', 'split-1', 19, 4000, 'split', '2026-12-21');
    for (const statement of statements) db.exec(statement);

    const parents = db.prepare('SELECT scope, client_ref, amount_paise, mode FROM local_supplier_advance_payments ORDER BY scope, client_ref').all()
      .map(row => ({ ...row }));
    assert.deepEqual(parents, [
      { scope: 'company-a', client_ref: 'single-1', amount_paise: 7000, mode: 'cash' },
      { scope: 'company-a', client_ref: 'split-1', amount_paise: 10000, mode: 'split' },
      { scope: 'company-b', client_ref: 'split-1', amount_paise: 4000, mode: 'split' },
    ]);

    const insert = db.prepare('INSERT INTO local_supplier_advance_settlements(scope, payment_client_ref, mode, amount_paise) VALUES (?, ?, ?, ?)');
    insert.run('company-a', 'split-1', 'cash', 2000);
    insert.run('company-a', 'split-1', 'bank', 3000);
    insert.run('company-a', 'split-1', 'upi', 5000);
    insert.run('company-b', 'split-1', 'cash', 4000);
    assert.throws(() => insert.run('company-a', 'split-1', 'card', 1), /supplier payment settlement total exceeds parent/);
    assert.throws(() => insert.run('company-a', 'single-1', 'bank', 100), /supplier settlements require split payment/);
    assert.throws(() => insert.run('company-b', 'split-1', 'cheque', 1));
    assert.throws(() => insert.run('company-a', 'missing-parent', 'cash', 1));
    assert.equal(db.prepare('SELECT COUNT(*) AS n FROM local_supplier_advance_settlements WHERE scope = ? AND payment_client_ref = ?')
      .get('company-b', 'split-1').n, 1);
    assert.throws(() => db.exec('UPDATE local_supplier_advance_settlements SET amount_paise = 1'), /posted supplier settlement is immutable/);
    assert.throws(() => db.exec('DELETE FROM local_supplier_advance_settlements'), /posted supplier settlement is immutable/);
  } finally {
    db.close();
  }
});
