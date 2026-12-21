import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const schemas = new URL('../app/schemas/com.example.pos.data.PosDb/', import.meta.url);
const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const schema = version => JSON.parse(readFileSync(new URL(`${version}.json`, schemas), 'utf8')).database.entities;

test('Room 23 to 24 stores company-scoped customer receipt source and unique Payment-In number', () => {
  const previous = schema('23');
  // Room 24's export is absent. The 24→25 migration only adds stock-adjustment
  // storage, so the v25 receipt entity is the unchanged expected schema.
  const current = schema('25');
  const db = new DatabaseSync(':memory:');
  try {
    const counter = previous.find(entity => entity.tableName === 'local_voucher_counters');
    assert.ok(counter);
    db.exec(counter.createSql.replaceAll('${TABLE_NAME}', counter.tableName));
    for (const index of counter.indices ?? []) db.exec(index.createSql.replaceAll('${TABLE_NAME}', counter.tableName));
    const source = readFileSync(sourcePath, 'utf8');
    const start = source.indexOf('val MIGRATION_23_24');
    const end = source.indexOf('val MIGRATION_24_25', start);
    assert.ok(start >= 0 && end > start, 'Room migration 23→24 must be present');
    const block = source.slice(start, end);
    const nextStart = source.indexOf('val MIGRATION_24_25');
    const nextEnd = source.indexOf('val MIGRATION_25_26', nextStart);
    assert.ok(nextStart >= 0 && nextEnd > nextStart, 'Room migration 24→25 must be present');
    assert.doesNotMatch(source.slice(nextStart, nextEnd), /local_customer_receipts/,
      'Room migration 24→25 must leave customer receipt storage unchanged');
    const create = block.match(/db\.execSQL\(\s*"""([\s\S]*?)"""\s*\)/);
    assert.ok(create);
    const statements = [create[1].trim(), ...[...block.slice(create.index + create[0].length)
      .matchAll(/db\.execSQL\(\s*"([^"]+)"\s*\)/g)].map(match => match[1])];
    for (const statement of statements) db.exec(statement);
    const entity = current.find(row => row.tableName === 'local_customer_receipts');
    assert.ok(entity);
    assert.deepEqual(db.prepare('PRAGMA table_info(local_customer_receipts)').all().map(row => row.name),
      entity.fields.map(field => field.columnName));
    const indexes = new Set(db.prepare('PRAGMA index_list(local_customer_receipts)').all().map(row => row.name));
    for (const index of entity.indices) assert.ok(indexes.has(index.name));
    const insert = db.prepare(`INSERT INTO local_customer_receipts
      (scope, client_ref, party_id, party_name, amount_paise, mode, payment_in_no, txn_date, narration,
       cheque_number_enc, cheque_last4, cheque_date, cheque_bank_name, posted_at_millis, actor_user_id)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`);
    insert.run('company-a', 'receipt-1', 51, 'Customer A', 75250, 'cash', 'RCV/26-27/0001', '2026-12-20', 'advance', null, null, null, null, 1, 12);
    assert.throws(() => insert.run('company-a', 'receipt-2', 51, 'Customer A', 75250, 'cash', 'RCV/26-27/0001', '2026-12-20', '', null, null, null, null, 2, 12), /UNIQUE constraint/);
    assert.throws(() => insert.run('company-a', 'bad-mode', 51, 'Customer A', 75250, 'credit', 'RCV/26-27/0002', '2026-12-20', '', null, null, null, null, 3, 12), /CHECK constraint/);
    assert.throws(() => insert.run('company-a', 'bad-cheque', 51, 'Customer A', 75250, 'cheque', 'RCV/26-27/0003', '2026-12-20', '', null, null, null, null, 4, 12), /CHECK constraint/);
  } finally {
    db.close();
  }
});
