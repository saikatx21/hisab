import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const schemaDir = new URL('../app/schemas/com.example.pos.data.PosDb/', import.meta.url);
const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const schema = version => JSON.parse(readFileSync(new URL(`${version}.json`, schemaDir), 'utf8')).database.entities;

test('Room 21 to 22 adds indexed company-scoped Expense source history', () => {
  const oldEntities = schema('21');
  const newEntities = schema('22');
  const db = new DatabaseSync(':memory:');
  try {
    for (const tableName of ['local_ledger_vouchers', 'local_voucher_counters']) {
      const table = oldEntities.find(row => row.tableName === tableName);
      assert.ok(table);
      db.exec(table.createSql.replaceAll('${TABLE_NAME}', tableName));
      for (const index of table.indices ?? []) db.exec(index.createSql.replaceAll('${TABLE_NAME}', tableName));
    }
    const source = readFileSync(sourcePath, 'utf8');
    const start = source.indexOf('val MIGRATION_21_22');
    const end = source.indexOf('val MIGRATION_22_23', start);
    assert.ok(start >= 0 && end > start, 'Room migration 21→22 must be present');
    const block = source.slice(start, end);
    const createTable = block.match(/db\.execSQL\(\s*"""([\s\S]*?)"""\s*\)/);
    assert.ok(createTable);
    const statements = [createTable[1].trim(), ...[...block.slice(createTable.index + createTable[0].length)
      .matchAll(/db\.execSQL\(\s*"([^"]+)"\s*\)/g)].map(match => match[1])];
    assert.equal(statements.length, 4, 'table creation and all three indexes must be exercised');
    for (const statement of statements) db.exec(statement);

    const entity = newEntities.find(row => row.tableName === 'local_expense_documents');
    assert.ok(entity);
    assert.deepEqual(db.prepare('PRAGMA table_info(local_expense_documents)').all().map(column => column.name),
      entity.fields.map(field => field.columnName));
    const indexes = new Set(db.prepare('PRAGMA index_list(local_expense_documents)').all().map(row => row.name));
    for (const index of entity.indices) assert.ok(indexes.has(index.name));
    const insert = db.prepare(`INSERT INTO local_expense_documents
      (scope, client_ref, category_id, category_account_code, category_name, amount_paise, mode,
       txn_date, narration, item_id, item_name, cheque_number_enc, cheque_last4, cheque_date,
       cheque_bank_name, posted_at_millis, actor_user_id)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`);
    insert.run('company-a', 'expense-1', 4, 'exp:company-a:rent', 'Rent', 1000, 'cash', '2026-12-20', '', null, null, null, null, null, null, 1, 7);
    insert.run('company-a', 'expense-2', 4, 'exp:company-a:rent', 'Rent', 2000, 'cheque', '2026-12-20', '', null, null, 'enc:v1:x', '1234', '2026-12-20', 'Sample Bank', 2, 7);
    assert.throws(() => insert.run('company-a', 'bad', 4, 'exp:company-a:rent', 'Rent', 0, 'cash', '2026-12-20', '', null, null, null, null, null, null, 3, 7), /CHECK constraint/);
    assert.throws(() => insert.run('company-a', 'bad-item', 4, 'exp:company-a:rent', 'Rent', 1000, 'cash', '2026-12-20', '', 'sku', null, null, null, null, null, 3, 7), /CHECK constraint/);
  } finally {
    db.close();
  }
});
