import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const source = readFileSync(sourcePath, 'utf8');

test('Room 28 to 29 adds immutable company-scoped split receipt rows without changing existing receipts', () => {
  const start = source.indexOf('val MIGRATION_28_29');
  const end = source.indexOf('val MIGRATION_29_30', start);
  assert.ok(start >= 0 && end > start, 'Room migration 28→29 must be present');
  const block = source.slice(start, end);
  assert.match(source, /LocalCustomerReceiptSettlementEntity::class[\s\S]*version = 31/);
  assert.match(source, /MIGRATION_27_28, MIGRATION_28_29, MIGRATION_29_30/);
  const statements = [...block.matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.ok(statements.length >= 4, 'migration must create the table, index, and integrity triggers');

  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    db.exec(`CREATE TABLE local_customer_receipts (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, party_id INTEGER NOT NULL,
      amount_paise INTEGER NOT NULL CHECK(amount_paise > 0), mode TEXT NOT NULL,
      payment_in_no TEXT NOT NULL, txn_date TEXT NOT NULL,
      PRIMARY KEY(scope, client_ref)
    )`);
    db.prepare('INSERT INTO local_customer_receipts VALUES (?, ?, ?, ?, ?, ?, ?)')
      .run('company-a', 'single-1', 51, 7000, 'cash', 'RCV/26-27/0001', '2026-12-20');
    db.prepare('INSERT INTO local_customer_receipts VALUES (?, ?, ?, ?, ?, ?, ?)')
      .run('company-a', 'split-1', 51, 10000, 'split', 'RCV/26-27/0002', '2026-12-21');
    db.prepare('INSERT INTO local_customer_receipts VALUES (?, ?, ?, ?, ?, ?, ?)')
      .run('company-b', 'split-1', 51, 4000, 'split', 'RCV/26-27/0001', '2026-12-21');
    for (const statement of statements) db.exec(statement);

    const parentRows = db.prepare('SELECT scope, client_ref, amount_paise, mode FROM local_customer_receipts ORDER BY scope, client_ref').all()
      .map(row => ({ ...row }));
    assert.deepEqual(parentRows, [
      { scope: 'company-a', client_ref: 'single-1', amount_paise: 7000, mode: 'cash' },
      { scope: 'company-a', client_ref: 'split-1', amount_paise: 10000, mode: 'split' },
      { scope: 'company-b', client_ref: 'split-1', amount_paise: 4000, mode: 'split' },
    ]);
    const insert = db.prepare('INSERT INTO local_customer_receipt_settlements(scope, receipt_client_ref, mode, amount_paise) VALUES (?, ?, ?, ?)');
    insert.run('company-a', 'split-1', 'cash', 2000);
    insert.run('company-a', 'split-1', 'bank', 3000);
    insert.run('company-a', 'split-1', 'upi', 5000);
    assert.throws(() => insert.run('company-a', 'split-1', 'card', 1), /settlement total exceeds receipt amount/);
    assert.throws(() => insert.run('company-a', 'single-1', 'bank', 100), /settlements require split receipt/);
    assert.throws(() => insert.run('company-b', 'split-1', 'cheque', 1));
    assert.throws(() => insert.run('company-a', 'missing-parent', 'cash', 1));
    assert.throws(() => db.exec("UPDATE local_customer_receipt_settlements SET amount_paise = 1"), /posted receipt settlement is immutable/);
    assert.throws(() => db.exec("DELETE FROM local_customer_receipt_settlements"), /posted receipt settlement is immutable/);
    assert.throws(() => insert.run('company-b', 'split-1', 'cash', 5000), /settlement total exceeds receipt amount/);
  } finally {
    db.close();
  }
});
