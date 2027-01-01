import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 34 to 35 creates a company-scoped durable party geofence outbox', () => {
  const start = source.indexOf('val MIGRATION_34_35');
  const end = source.indexOf('val MIGRATION_35_36', start);
  assert.ok(start >= 0 && end > start, 'Room 34→35 migration must precede the database declaration');
  assert.match(source, /LocalPartyGeofenceSyncOutboxEntity::class[\s\S]*version = 42/);
  assert.match(source, /MIGRATION_33_34, MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const statements = [...source.slice(start, end).matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.equal(statements.length, 2);

  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    for (const statement of statements) db.exec(statement);
    const insert = db.prepare(`INSERT INTO local_party_geofence_sync_outbox
      (scope, party_id, actor_user_id, latitude_e7, longitude_e7, radius_m, capture_accuracy_m)
      VALUES (?, ?, ?, ?, ?, ?, ?)`);
    insert.run('company-a', 41, 8, 185200000, 738500000, 75, 12);
    insert.run('company-b', 41, 9, 185200000, 738500000, 100, 20);
    assert.throws(() => insert.run('company-a', 42, 8, 900000001, 0, 75, 12), /CHECK constraint failed/);
    assert.throws(() => insert.run('company-a', 43, 8, 0, 0, 20, 12), /CHECK constraint failed/);

    const row = db.prepare(`SELECT scope, party_id, state, attempt_count
      FROM local_party_geofence_sync_outbox WHERE scope = 'company-a' AND party_id = 41`).get();
    assert.deepEqual({ ...row }, { scope: 'company-a', party_id: 41, state: 'pending', attempt_count: 0 });
    db.prepare(`UPDATE local_party_geofence_sync_outbox
      SET attempt_count = attempt_count + 1, last_attempt_at_millis = 1000, last_error = NULL
      WHERE scope = 'company-a' AND party_id = 41`).run();
    db.prepare(`UPDATE local_party_geofence_sync_outbox
      SET state = 'synced', synced_at_millis = 2000 WHERE scope = 'company-a' AND party_id = 41`).run();
    assert.equal(db.prepare(`SELECT state FROM local_party_geofence_sync_outbox
      WHERE scope = 'company-a' AND party_id = 41`).get().state, 'synced');
    assert.throws(() => db.prepare(`INSERT INTO local_party_geofence_sync_outbox
      (scope, party_id, actor_user_id, latitude_e7, longitude_e7, radius_m, capture_accuracy_m, state)
      VALUES ('company-a', 44, 8, 0, 0, 75, 12, 'invalid')`).run(), /CHECK constraint failed/);
  } finally {
    db.close();
  }
});
