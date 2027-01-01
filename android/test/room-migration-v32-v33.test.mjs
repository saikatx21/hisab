import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 32 to 33 adds durable GRN sync and immutable FIFO lot mappings', () => {
  const start = source.indexOf('val MIGRATION_32_33');
  const end = source.indexOf('val MIGRATION_33_34', start);
  assert.ok(start >= 0 && end > start, 'Room 32→33 migration must be registered before the database declaration');
  assert.match(source, /LocalGrnSyncOutboxEntity::class, LocalGrnRemoteLotMappingEntity::class[\s\S]*version = 42/);
  assert.match(source, /MIGRATION_31_32, MIGRATION_32_33, MIGRATION_33_34, MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const statements = [...source.slice(start, end).matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.ok(statements.length >= 9, 'migration should create the outbox/mapping tables, indexes, backfill and guards');
  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    db.exec(`CREATE TABLE local_grns (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, PRIMARY KEY(scope, client_ref)
    )`);
    db.exec(`CREATE TABLE local_fifo_lots (
      scope TEXT NOT NULL, lot_id INTEGER NOT NULL, product_id TEXT NOT NULL,
      PRIMARY KEY(scope, lot_id)
    )`);
    db.exec(`CREATE TABLE local_grn_lines (
      scope TEXT NOT NULL, grn_client_ref TEXT NOT NULL, line_number INTEGER NOT NULL,
      lot_id INTEGER NOT NULL, product_id TEXT NOT NULL,
      PRIMARY KEY(scope, grn_client_ref, line_number),
      FOREIGN KEY(scope, grn_client_ref) REFERENCES local_grns(scope, client_ref),
      FOREIGN KEY(scope, lot_id) REFERENCES local_fifo_lots(scope, lot_id)
    )`);
    db.exec("INSERT INTO local_grns VALUES ('company-a', 'grn-old')");
    db.exec("INSERT INTO local_fifo_lots VALUES ('company-a', 10, 'tea')");
    db.exec("INSERT INTO local_fifo_lots VALUES ('company-a', 11, 'coffee')");
    db.exec("INSERT INTO local_grn_lines VALUES ('company-a', 'grn-old', 1, 10, 'tea')");
    db.exec("INSERT INTO local_grn_lines VALUES ('company-a', 'grn-old', 2, 11, 'coffee')");
    for (const statement of statements) db.exec(statement);

    const seeded = db.prepare('SELECT state FROM local_grn_sync_outbox WHERE scope = ? AND grn_client_ref = ?')
      .get('company-a', 'grn-old');
    assert.equal(seeded.state, 'pending', 'existing local GRNs must be scheduled for Worker verification');
    db.exec("INSERT INTO local_grns VALUES ('company-a', 'grn-new')");
    db.prepare(`INSERT INTO local_grn_sync_outbox(scope, grn_client_ref) VALUES (?, ?)`)
      .run('company-a', 'grn-new');
    assert.throws(() => db.prepare(`INSERT INTO local_grn_sync_outbox(scope, grn_client_ref) VALUES (?, ?)`)
      .run('company-b', 'grn-old'), /FOREIGN KEY constraint failed/);

    const insertMapping = db.prepare(`INSERT INTO local_grn_remote_lot_mappings
      (scope, grn_client_ref, line_number, local_lot_id, remote_lot_id, product_id)
      VALUES (?, ?, ?, ?, ?, ?)`);
    insertMapping.run('company-a', 'grn-old', 1, 10, 700, 'tea');
    assert.throws(() => insertMapping.run('company-a', 'grn-old', 1, 10, 701, 'tea'), /UNIQUE constraint failed/);
    assert.throws(() => insertMapping.run('company-a', 'grn-old', 2, 11, 700, 'coffee'), /UNIQUE constraint failed/);
    assert.throws(() => insertMapping.run('company-a', 'grn-old', 2, 11, 701, 'wrong-item'), /does not match/);
    const verifyOutbox = db.prepare(`UPDATE local_grn_sync_outbox SET state = 'verified', remote_grn_id = 80, synced_at_millis = 200
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-old'`);
    assert.throws(() => verifyOutbox.run(), /mapping for every receipt line/);
    insertMapping.run('company-a', 'grn-old', 2, 11, 701, 'coffee');
    verifyOutbox.run();
    assert.equal(db.prepare(`SELECT state FROM local_grn_sync_outbox WHERE scope = 'company-a' AND grn_client_ref = 'grn-old'`).get().state, 'verified');
    assert.throws(() => db.prepare(`UPDATE local_grn_sync_outbox SET state = 'pending'
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-old'`).run(), /terminal GRN sync state is immutable/);
    assert.throws(() => db.prepare(`DELETE FROM local_grn_sync_outbox
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-old'`).run(), /GRN sync evidence is immutable/);
    assert.throws(() => db.prepare(`UPDATE local_grn_remote_lot_mappings SET remote_lot_id = 701
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-old' AND line_number = 1`).run(), /immutable/);
    assert.throws(() => db.prepare(`DELETE FROM local_grn_remote_lot_mappings
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-old' AND line_number = 1`).run(), /immutable/);
    assert.throws(() => db.prepare(`UPDATE local_grn_sync_outbox SET state = 'verified'
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-new'`).run(), /CHECK constraint failed/);
  } finally {
    db.close();
  }
});
