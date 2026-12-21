import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const schemaDir = new URL('../app/schemas/com.example.pos.data.PosDb/', import.meta.url);
const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const schema = version => JSON.parse(readFileSync(new URL(`${version}.json`, schemaDir), 'utf8')).database.entities;

test('Room 22 to 23 adds indexed company-scoped supplier advance source history', () => {
  const oldEntities = schema('22');
  const newEntities = schema('23');
  const db = new DatabaseSync(':memory:');
  try {
    for (const tableName of ['local_ledger_vouchers', 'local_voucher_counters']) {
      const table = oldEntities.find(row => row.tableName === tableName);
      assert.ok(table);
      db.exec(table.createSql.replaceAll('${TABLE_NAME}', tableName));
      for (const index of table.indices ?? []) db.exec(index.createSql.replaceAll('${TABLE_NAME}', tableName));
    }
    const source = readFileSync(sourcePath, 'utf8');
    const start = source.indexOf('val MIGRATION_22_23');
    const end = source.indexOf('val MIGRATION_23_24', start);
    assert.ok(start >= 0 && end > start, 'Room migration 22→23 must be present');
    const block = source.slice(start, end);
    const createTable = block.match(/db\.execSQL\(\s*"""([\s\S]*?)"""\s*\)/);
    assert.ok(createTable);
    const statements = [createTable[1].trim(), ...[...block.slice(createTable.index + createTable[0].length)
      .matchAll(/db\.execSQL\(\s*"([^"]+)"\s*\)/g)].map(match => match[1])];
    assert.equal(statements.length, 3, 'table creation and both indexes must be exercised');
    for (const statement of statements) db.exec(statement);

    const entity = newEntities.find(row => row.tableName === 'local_supplier_advance_payments');
    assert.ok(entity);
    assert.deepEqual(db.prepare('PRAGMA table_info(local_supplier_advance_payments)').all().map(row => row.name),
      entity.fields.map(field => field.columnName));
    const indexes = new Set(db.prepare('PRAGMA index_list(local_supplier_advance_payments)').all().map(row => row.name));
    for (const index of entity.indices) assert.ok(indexes.has(index.name));
    const insert = db.prepare(`INSERT INTO local_supplier_advance_payments
      (scope, client_ref, party_id, party_name, amount_paise, mode, txn_date, narration,
       cheque_number_enc, cheque_last4, cheque_date, cheque_bank_name, posted_at_millis, actor_user_id)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`);
    insert.run('company-a', 'cash-1', 44, 'Supplier', 1000, 'cash', '2026-12-20', '', null, null, null, null, 1, 7);
    insert.run('company-a', 'cheque-1', 44, 'Supplier', 2000, 'cheque', '2026-12-20', '', 'enc:v1:x', '1234', '2026-12-20', 'Sample Bank', 2, 7);
    assert.throws(() => insert.run('company-a', 'bad-mode', 44, 'Supplier', 1000, 'credit', '2026-12-20', '', null, null, null, null, 3, 7), /CHECK constraint/);
    assert.throws(() => insert.run('company-a', 'bad-cheque', 44, 'Supplier', 1000, 'cheque', '2026-12-20', '', null, null, null, null, 4, 7), /CHECK constraint/);
    assert.throws(() => insert.run('company-a', 'cash-cheque', 44, 'Supplier', 1000, 'cash', '2026-12-20', '', 'enc:v1:x', '1234', '2026-12-20', 'Sample Bank', 5, 7), /CHECK constraint/);
  } finally {
    db.close();
  }
});
