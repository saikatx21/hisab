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

test('Room 19 to 20 preserves local vouchers and counters while adding actor and lock fields', () => {
  const oldEntities = schema('19');
  const newEntities = schema('20');
  const db = new DatabaseSync(':memory:');
  try {
    for (const tableName of ['local_ledger_vouchers', 'local_voucher_counters']) {
      const table = entity(oldEntities, tableName);
      db.exec(table.createSql.replaceAll('${TABLE_NAME}', tableName));
      for (const index of table.indices ?? []) db.exec(index.createSql.replaceAll('${TABLE_NAME}', tableName));
    }
    db.prepare(`INSERT INTO local_ledger_vouchers
      (scope, client_ref, type, reference, narration, voucher_date, total_paise, line_count, posted_at_millis)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`)
      .run('company-a', 'journal-a', 'journal', 'JV/26-27/000001', 'Opening journal', '2026-12-20', 2500, 2, 1234);
    db.prepare(`INSERT INTO local_voucher_counters
      (scope, financial_year, series, next_number) VALUES (?, ?, ?, ?)`)
      .run('company-a', '26-27', 'JV', 2);

    const source = readFileSync(sourcePath, 'utf8');
    const start = source.indexOf('val MIGRATION_19_20');
    const end = source.indexOf('val MIGRATION_20_21', start);
    assert.ok(start >= 0 && end > start, 'Room migration 19→20 must be present');
    const statements = [...source.slice(start, end).matchAll(/db\.execSQL\(\s*"([^"]+)"\s*\)/g)]
      .map(match => match[1]);
    assert.equal(statements.length, 2, 'both additive migration statements must be exercised');
    for (const statement of statements) db.exec(statement);

    for (const tableName of ['local_ledger_vouchers', 'local_voucher_counters']) {
      assert.deepEqual(
        db.prepare(`PRAGMA table_info(${tableName})`).all().map(column => column.name),
        entity(newEntities, tableName).fields.map(field => field.columnName),
      );
    }
    assert.deepEqual({ ...db.prepare(`SELECT scope, client_ref, type, reference, narration, voucher_date,
      total_paise, line_count, posted_at_millis, actor_user_id FROM local_ledger_vouchers`).get() }, {
      scope: 'company-a', client_ref: 'journal-a', type: 'journal', reference: 'JV/26-27/000001',
      narration: 'Opening journal', voucher_date: '2026-12-20', total_paise: 2500, line_count: 2,
      posted_at_millis: 1234, actor_user_id: null,
    });
    assert.deepEqual({ ...db.prepare(`SELECT scope, financial_year, series, next_number, is_locked
      FROM local_voucher_counters`).get() }, {
      scope: 'company-a', financial_year: '26-27', series: 'JV', next_number: 2, is_locked: 0,
    });
  } finally {
    db.close();
  }
});
