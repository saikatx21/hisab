import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const source = readFileSync(sourcePath, 'utf8');

test('Room 25 to 26 stores immutable, company-scoped credit-note sources linked to local sales', () => {
  const start = source.indexOf('val MIGRATION_25_26');
  const end = source.indexOf('val MIGRATION_26_27', start);
  assert.ok(start >= 0 && end > start, 'Room migration 25→26 must be present');
  const block = source.slice(start, end);
  assert.match(source, /@Database\([\s\S]*?version = 42/);
  assert.match(source, /MIGRATION_23_24, MIGRATION_24_25, MIGRATION_25_26, MIGRATION_26_27, MIGRATION_27_28, MIGRATION_28_29, MIGRATION_29_30, MIGRATION_30_31, MIGRATION_31_32, MIGRATION_32_33, MIGRATION_33_34, MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const statements = [...block.matchAll(/db\.execSQL\(\s*"""([\s\S]*?)"""\s*\)|db\.execSQL\(\s*"([^"]+)"\s*\)/g)]
    .map(match => (match[1] ?? match[2]).trim());
  assert.ok(statements.length >= 4, 'Migration must create the source table, indexes, and immutable triggers');

  const db = new DatabaseSync(':memory:');
  try {
    db.exec(`CREATE TABLE local_sale_documents (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, PRIMARY KEY(scope, client_ref)
    )`);
    db.exec('PRAGMA foreign_keys = ON');
    for (const statement of statements) db.exec(statement);
    const columnInfo = db.prepare('PRAGMA table_info(local_credit_notes)').all();
    const columns = columnInfo.map(row => row.name);
    assert.deepEqual(columns, [
      'scope', 'client_ref', 'original_sale_client_ref', 'business_date', 'document_number',
      'total_paise', 'refund_mode', 'tax_adjusted', 'source_json', 'calculation_json',
      'created_at_millis', 'actor_user_id',
    ]);
    const indexes = new Set(db.prepare('PRAGMA index_list(local_credit_notes)').all().map(row => row.name));
    assert.ok(indexes.has('index_local_credit_notes_scope_document_number'));
    assert.ok(indexes.has('index_local_credit_notes_scope_original_sale_date'));
    assert.deepEqual(
      columnInfo.filter(row => row.pk > 0).sort((a, b) => a.pk - b.pk).map(row => row.name),
      ['scope', 'client_ref'],
    );
    assert.equal(columnInfo.find(row => row.name === 'tax_adjusted').type, 'INTEGER');
    assert.equal(columnInfo.find(row => row.name === 'tax_adjusted').notnull, 1);
    const documentIndex = db.prepare('PRAGMA index_list(local_credit_notes)').all()
      .find(row => row.name === 'index_local_credit_notes_scope_document_number');
    assert.equal(documentIndex.unique, 1);
    assert.deepEqual(
      db.prepare('PRAGMA index_info(index_local_credit_notes_scope_document_number)').all().map(row => row.name),
      ['scope', 'document_number'],
    );
    const foreignKey = db.prepare('PRAGMA foreign_key_list(local_credit_notes)').all();
    assert.equal(foreignKey.length, 2);
    assert.ok(foreignKey.every(row => row.table === 'local_sale_documents' && row.on_update === 'RESTRICT' && row.on_delete === 'RESTRICT'));
    assert.deepEqual(foreignKey.sort((a, b) => a.seq - b.seq).map(row => [row.from, row.to]), [
      ['scope', 'scope'], ['original_sale_client_ref', 'client_ref'],
    ]);

    db.prepare('INSERT INTO local_sale_documents(scope, client_ref) VALUES (?, ?)').run('company-a', 'sale-a');
    const insert = db.prepare(`INSERT INTO local_credit_notes
      (scope, client_ref, original_sale_client_ref, business_date, document_number, total_paise,
       refund_mode, tax_adjusted, source_json, calculation_json, created_at_millis, actor_user_id)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`);
    const row = ['company-a', 'cn-a', 'sale-a', '2026-12-20', 'CN-1', 100, 'cash', 0, '{}', '{}', 10, 7];
    insert.run(...row);
    assert.throws(() => insert.run(...row.slice(0, 1), 'cn-b', ...row.slice(2)), /UNIQUE constraint/);
    assert.throws(() => insert.run('company-b', 'cn-x', 'sale-a', ...row.slice(3)), /FOREIGN KEY constraint/);
    assert.throws(() => db.prepare("UPDATE local_credit_notes SET source_json = '{\"changed\":true}' WHERE scope = ? AND client_ref = ?")
      .run('company-a', 'cn-a'), /posted credit note source is immutable/);
    assert.throws(() => db.prepare('DELETE FROM local_credit_notes WHERE scope = ? AND client_ref = ?')
      .run('company-a', 'cn-a'), /posted credit note source is immutable/);
    assert.equal(db.prepare('SELECT COUNT(*) AS count FROM local_credit_notes WHERE scope = ?').get('company-a').count, 1);
  } finally {
    db.close();
  }
});
