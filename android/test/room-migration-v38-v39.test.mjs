import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 38 to 39 adds nullable party attribution to immutable journal lines', () => {
  const start = source.indexOf('val MIGRATION_38_39');
  const end = source.indexOf('@Database', start);
  assert.ok(start >= 0 && end > start);
  assert.match(source, /@ColumnInfo\(name = "party_id"\) val partyId: Int\? = null/);
  assert.match(source, /LocalLedgerLineEntity::class[\s\S]*version = 39/);
  assert.match(source, /MIGRATION_37_38, MIGRATION_38_39/);
  const statements = [...source.slice(start, end).matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.equal(statements.length, 2);

  const db = new DatabaseSync(':memory:');
  try {
    db.exec(`CREATE TABLE local_ledger_lines (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, line_number INTEGER NOT NULL,
      account_code TEXT NOT NULL, debit_paise INTEGER NOT NULL, credit_paise INTEGER NOT NULL,
      PRIMARY KEY(scope, client_ref, line_number)
    )`);
    db.prepare('INSERT INTO local_ledger_lines VALUES (?, ?, ?, ?, ?, ?)')
      .run('company-a', 'journal-existing', 0, '2000', 0, 5000);
    for (const statement of statements) db.exec(statement);
    assert.equal(db.prepare('SELECT party_id FROM local_ledger_lines WHERE client_ref = ?').get('journal-existing').party_id, null);
    db.prepare('UPDATE local_ledger_lines SET party_id = ? WHERE client_ref = ?').run(17, 'journal-existing');
    assert.equal(db.prepare('SELECT party_id FROM local_ledger_lines WHERE client_ref = ?').get('journal-existing').party_id, 17);
    assert.equal(
      db.prepare("SELECT COUNT(*) AS n FROM sqlite_master WHERE type = 'index' AND name = 'index_local_ledger_lines_scope_party_id'").get().n,
      1,
    );
  } finally {
    db.close();
  }
});
