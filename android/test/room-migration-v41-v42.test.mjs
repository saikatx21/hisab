import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 41 to 42 preserves legacy ledger party IDs and adds the column when absent', () => {
  const entityMarker = source.indexOf('tableName = "local_ledger_lines"');
  const entityStart = source.lastIndexOf('@Entity(', entityMarker);
  const entityEnd = source.indexOf('data class LocalLedgerReportLineEntity', entityStart);
  assert.ok(entityStart >= 0 && entityEnd > entityStart);
  const entity = source.slice(entityStart, entityEnd);
  assert.match(entity, /Index\(value = \["scope", "party_id"\], name = "index_local_ledger_lines_scope_party_id"\)/);
  assert.match(entity, /@ColumnInfo\(name = "party_id"\) val partyId: Int\? = null/);

  const migrationStart = source.indexOf('val MIGRATION_41_42');
  const migrationEnd = source.indexOf('@Database', migrationStart);
  assert.ok(migrationStart >= 0 && migrationEnd > migrationStart);
  assert.match(source, /MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  assert.match(source, /LocalLedgerLineEntity::class[\s\S]*version = 42/);
  const migration = source.slice(migrationStart, migrationEnd);
  assert.match(migration, /PRAGMA table_info\(`local_ledger_lines`\)/);
  assert.match(migration, /if \(!hasPartyId\)/);
  const statements = [...migration.matchAll(/db\.execSQL\("([^"]+)"\)/g)].map(match => match[1]);
  assert.deepEqual(statements, [
    'ALTER TABLE local_ledger_lines ADD COLUMN party_id INTEGER',
    'CREATE INDEX IF NOT EXISTS index_local_ledger_lines_scope_party_id ON local_ledger_lines (scope, party_id)',
  ]);

  for (const hasPartyId of [false, true]) {
    const db = new DatabaseSync(':memory:');
    try {
      db.exec(`CREATE TABLE local_ledger_lines (
        scope TEXT NOT NULL, client_ref TEXT NOT NULL, line_number INTEGER NOT NULL,
        account_code TEXT NOT NULL, debit_paise INTEGER NOT NULL, credit_paise INTEGER NOT NULL
        ${hasPartyId ? ', party_id INTEGER' : ''},
        PRIMARY KEY(scope, client_ref, line_number)
      )`);
      db.exec(`INSERT INTO local_ledger_lines
        (scope, client_ref, line_number, account_code, debit_paise, credit_paise${hasPartyId ? ', party_id' : ''})
        VALUES ('company-a', 'voucher-a', 1, '1000', 500, 0${hasPartyId ? ', 27' : ''})`);
      if (!hasPartyId) db.exec(statements[0]);
      db.exec(statements[1]);
      const columns = db.prepare('PRAGMA table_info(local_ledger_lines)').all().map(row => row.name);
      assert.ok(columns.includes('party_id'));
      assert.equal(db.prepare('SELECT party_id FROM local_ledger_lines').get().party_id, hasPartyId ? 27 : null);
      assert.ok(db.prepare("SELECT 1 FROM sqlite_master WHERE type = 'index' AND name = 'index_local_ledger_lines_scope_party_id'").get());
    } finally {
      db.close();
    }
  }
});
