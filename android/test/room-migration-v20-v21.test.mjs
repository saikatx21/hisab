import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const schemaDir = new URL('../app/schemas/com.example.pos.data.PosDb/', import.meta.url);
const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const schema = version => JSON.parse(readFileSync(new URL(`${version}.json`, schemaDir), 'utf8')).database.entities;
const entity = (entities, tableName) => {
  const value = entities.find(row => row.tableName === tableName);
  assert.ok(value, `Room schema is missing ${tableName}`);
  return value;
};

test('Room 20 to 21 adds scoped Other Income source history with safe cheque storage constraints', () => {
  const oldEntities = schema('20');
  const newEntities = schema('21');
  const db = new DatabaseSync(':memory:');
  try {
    for (const tableName of ['local_ledger_vouchers', 'local_voucher_counters']) {
      const table = entity(oldEntities, tableName);
      db.exec(table.createSql.replaceAll('${TABLE_NAME}', tableName));
      for (const index of table.indices ?? []) db.exec(index.createSql.replaceAll('${TABLE_NAME}', tableName));
    }
    db.prepare(`INSERT INTO local_ledger_vouchers
      (scope, client_ref, type, reference, narration, voucher_date, total_paise, line_count, posted_at_millis, actor_user_id)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`)
      .run('company-a', 'old-journal', 'journal', 'JV/26-27/000001', 'Prior journal', '2026-12-20', 500, 2, 1000, 7);

    const source = readFileSync(sourcePath, 'utf8');
    const start = source.indexOf('val MIGRATION_20_21');
    const end = source.indexOf('val MIGRATION_21_22', start);
    assert.ok(start >= 0 && end > start, 'Room migration 20→21 must be present');
    const block = source.slice(start, end);
    const createTable = block.match(/db\.execSQL\(\s*"""([\s\S]*?)"""\s*\)/);
    assert.ok(createTable, 'source table creation must use a readable multiline SQL literal');
    const statements = [createTable[1].trim(), ...[...block.slice(createTable.index + createTable[0].length)
      .matchAll(/db\.execSQL\(\s*"([^"]+)"\s*\)/g)].map(match => match[1])];
    assert.equal(statements.length, 4, 'table creation and all three indexes must be exercised');
    for (const statement of statements) db.exec(statement);

    const table = entity(newEntities, 'local_other_income_documents');
    assert.deepEqual(
      db.prepare('PRAGMA table_info(local_other_income_documents)').all().map(column => column.name),
      table.fields.map(field => field.columnName),
    );
    const actualIndexes = new Set(db.prepare('PRAGMA index_list(local_other_income_documents)').all().map(index => index.name));
    for (const expected of table.indices) assert.ok(actualIndexes.has(expected.name));
    assert.equal(db.prepare('SELECT narration, actor_user_id FROM local_ledger_vouchers WHERE client_ref = ?').get('old-journal').narration, 'Prior journal');

    const insert = db.prepare(`INSERT INTO local_other_income_documents
      (scope, client_ref, amount_paise, mode, txn_date, narration, item_id, item_name,
       category_name, cheque_number_enc, cheque_last4, cheque_date, cheque_bank_name, posted_at_millis, actor_user_id)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`);
    insert.run('company-a', 'cash-1', 1000, 'cash', '2026-12-20', 'Cash', null, null, null, null, null, null, null, 1001, 7);
    insert.run('company-a', 'cheque-1', 2000, 'cheque', '2026-12-20', 'Cheque', null, null, 'Interest', 'enc:v1:test', '3456', '2026-12-20', 'Sample Bank', 1002, 7);
    assert.throws(() => insert.run('company-a', 'bad-mode', 1000, 'credit', '2026-12-20', '', null, null, null, null, null, null, null, 1003, 7), /CHECK constraint/);
    assert.throws(() => insert.run('company-a', 'bad-item', 1000, 'cash', '2026-12-20', '', 'tea', null, null, null, null, null, null, 1004, 7), /CHECK constraint/);
    assert.throws(() => insert.run('company-a', 'bad-cheque', 1000, 'cheque', '2026-12-20', '', null, null, null, null, null, null, null, 1005, 7), /CHECK constraint/);
    assert.throws(() => insert.run('company-a', 'cash-cheque-data', 1000, 'cash', '2026-12-20', '', null, null, null, 'enc:v1:test', '3456', '2026-12-20', 'Sample Bank', 1006, 7), /CHECK constraint/);
    assert.throws(() => insert.run('company-a', 'cash-1', 1000, 'cash', '2026-12-20', '', null, null, null, null, null, null, null, 1007, 7), /UNIQUE constraint/);
  } finally {
    db.close();
  }
});
