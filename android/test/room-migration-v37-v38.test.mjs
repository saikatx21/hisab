import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 37 to 38 stores durable company-scoped cash and bank operations', () => {
  const start = source.indexOf('val MIGRATION_37_38');
  const end = source.indexOf('val MIGRATION_38_39', start);
  assert.ok(start >= 0 && end > start);
  assert.match(source, /LocalCashBankOperationEntity::class[\s\S]*version = 42/);
  assert.match(source, /MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const statements = [...source.slice(start, end).matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.equal(statements.length, 4);

  const db = new DatabaseSync(':memory:');
  try {
    for (const statement of statements) db.exec(statement);
    const insert = db.prepare(`INSERT INTO local_cash_bank_operations
      (scope, client_ref, operation_type, bank_account_id, kind, amount_paise, txn_date,
       reason, contra_account_code, created_at_millis)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`);
    insert.run('company-a', 'cash-1', 'cash_count', null, 'shortage', 100, '2026-12-28', 'drawer short', null, 1);
    insert.run('company-a', 'bank-1', 'bank_adjustment', 'bank-a', 'bank_charge', 250, '2026-12-28', 'monthly charge', '5401', 2);
    insert.run('company-a', 'transfer-1', 'cash_bank_transfer', 'bank-a', 'deposit', 500, '2026-12-28', 'cash deposit', null, 3);
    assert.throws(() => insert.run('company-a', 'no-bank', 'bank_adjustment', null, 'bank_charge', 1, '2026-12-28', 'bad shape', '5401', 4));
    assert.throws(() => insert.run('company-a', 'zero', 'cash_count', null, 'shortage', 0, '2026-12-28', 'zero', null, 5));
    assert.throws(() => insert.run('company-a', 'cash-1', 'cash_count', null, 'excess', 100, '2026-12-28', 'duplicate', null, 6));
    assert.throws(() => db.exec("UPDATE local_cash_bank_operations SET amount_paise = 101 WHERE client_ref = 'cash-1'"), /cash\/bank operation source is immutable/);
    assert.throws(() => db.exec("DELETE FROM local_cash_bank_operations WHERE client_ref = 'cash-1'"), /cash\/bank operation source cannot be deleted/);
    db.exec("UPDATE local_cash_bank_operations SET state = 'synced', synced_at_millis = 10 WHERE client_ref = 'cash-1'");
    const rows = db.prepare('SELECT operation_type, state FROM local_cash_bank_operations ORDER BY client_ref').all();
    assert.deepEqual(rows.map(row => row.state), ['pending', 'synced', 'pending']);
    assert.equal(db.prepare("SELECT COUNT(*) AS n FROM sqlite_master WHERE type = 'index' AND name = 'index_local_cash_bank_operations_scope_state_created'").get().n, 1);
  } finally {
    db.close();
  }
});
