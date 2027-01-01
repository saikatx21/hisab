import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 39 to 41 migrates legacy invoice-layer ranges without UPDATE target aliases', () => {
  const start = source.indexOf('val MIGRATION_39_41');
  const end = source.indexOf('val MIGRATION_40_41', start);
  assert.ok(start >= 0 && end > start);
  assert.match(source, /LocalGrnCostReconciliationEntity::class[\s\S]*version = 42/);
  assert.match(source, /MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const migration = source.slice(start, end);
  assert.doesNotMatch(migration, /UPDATE\s+local_purchase_grn_matches\s+AS\s/i);
  const statements = [...migration.matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.equal(statements.length, 6);

  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    db.exec(`CREATE TABLE local_grn_lines (
      scope TEXT NOT NULL, grn_client_ref TEXT NOT NULL, line_number INTEGER NOT NULL,
      PRIMARY KEY(scope, grn_client_ref, line_number)
    )`);
    db.exec(`CREATE TABLE local_purchase_grn_matches (
      scope TEXT NOT NULL, purchase_client_ref TEXT NOT NULL, line_number INTEGER NOT NULL,
      grn_client_ref TEXT NOT NULL, grn_line_number INTEGER NOT NULL, matched_quantity_milli INTEGER NOT NULL,
      PRIMARY KEY(scope, purchase_client_ref, line_number)
    )`);
    db.exec(`CREATE TABLE local_purchase_invoices (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, remote_purchase_id INTEGER NOT NULL,
      PRIMARY KEY(scope, client_ref)
    )`);
    db.exec("INSERT INTO local_grn_lines VALUES ('company-a', 'grn-1', 1)");
    db.exec("INSERT INTO local_purchase_invoices VALUES ('company-a', 'invoice-1', 70), ('company-a', 'invoice-2', 71)");
    db.exec(`INSERT INTO local_purchase_grn_matches
      (scope, purchase_client_ref, line_number, grn_client_ref, grn_line_number, matched_quantity_milli)
      VALUES ('company-a', 'invoice-1', 1, 'grn-1', 1, 1000), ('company-a', 'invoice-2', 1, 'grn-1', 1, 1000)`);
    for (const statement of statements) db.exec(statement);
    assert.equal(db.prepare(`SELECT matched_start_quantity_milli FROM local_purchase_grn_matches
      WHERE scope = 'company-a' AND purchase_client_ref = 'invoice-1' AND line_number = 1`).get().matched_start_quantity_milli, 0);
    assert.equal(db.prepare(`SELECT matched_start_quantity_milli FROM local_purchase_grn_matches
      WHERE scope = 'company-a' AND purchase_client_ref = 'invoice-2' AND line_number = 1`).get().matched_start_quantity_milli, 1000);
    assert.equal(db.prepare(`SELECT COUNT(*) AS count FROM local_grn_cost_reconciliations`).get().count, 0);
  } finally {
    db.close();
  }
});

test('Room 40 to 41 preserves the v40 database without destructive SQL', () => {
  const start = source.indexOf('val MIGRATION_40_41');
  const end = source.indexOf('@Database', start);
  assert.ok(start >= 0 && end > start);
  const migration = source.slice(start, end);
  assert.match(migration, /Migration\(40, 41\)/);
  assert.doesNotMatch(migration, /DROP\s+TABLE|DELETE\s+FROM|fallbackToDestructiveMigration/i);
});
