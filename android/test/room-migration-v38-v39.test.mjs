import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 38 to 39 permits explicit retry only from failed GRN sync state', () => {
  const start = source.indexOf('val MIGRATION_38_39');
  const end = source.indexOf('val MIGRATION_39_40', start);
  assert.ok(start >= 0 && end > start);
  assert.match(source, /version = 42/);
  assert.match(source, /MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const statements = [...source.slice(start, end).matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.equal(statements.length, 2);
  const db = new DatabaseSync(':memory:');
  try {
    db.exec(`CREATE TABLE local_grn_sync_outbox (
      scope TEXT NOT NULL, grn_client_ref TEXT NOT NULL, state TEXT NOT NULL,
      attempt_count INTEGER NOT NULL, last_attempt_at_millis INTEGER, last_error TEXT, remote_grn_id INTEGER,
      synced_at_millis INTEGER, PRIMARY KEY(scope, grn_client_ref)
    )`);
    db.exec(`CREATE TRIGGER local_grn_sync_terminal_state BEFORE UPDATE ON local_grn_sync_outbox
      WHEN OLD.state != 'pending' BEGIN SELECT RAISE(ABORT, 'terminal'); END`);
    db.exec("INSERT INTO local_grn_sync_outbox VALUES ('company-a', 'grn-1', 'failed', 2, NULL, 'temporary auth error', NULL, NULL)");
    for (const statement of statements) db.exec(statement);
    assert.equal(db.prepare(`UPDATE local_grn_sync_outbox SET state = 'pending', last_error = NULL
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-1' AND state = 'failed'`).run().changes, 1);
    assert.equal(db.prepare(`SELECT attempt_count FROM local_grn_sync_outbox WHERE scope = 'company-a' AND grn_client_ref = 'grn-1'`).get().attempt_count, 2);
    db.prepare(`UPDATE local_grn_sync_outbox SET attempt_count = 3, last_attempt_at_millis = 5
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-1' AND state = 'pending'`).run();
    db.prepare(`UPDATE local_grn_sync_outbox SET state = 'failed', last_error = 'still rejected'
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-1' AND state = 'pending'`).run();
    db.prepare(`UPDATE local_grn_sync_outbox SET state = 'pending', last_error = NULL
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-1' AND state = 'failed'`).run();
    assert.throws(() => db.prepare(`UPDATE local_grn_sync_outbox SET state = 'verified', remote_grn_id = 80,
      synced_at_millis = 10, last_error = 'unexpected' WHERE scope = 'company-a' AND grn_client_ref = 'grn-1'`).run(), /retry transition is invalid/);
    db.prepare(`UPDATE local_grn_sync_outbox SET state = 'failed', last_error = 'permanent error'
      WHERE scope = 'company-a' AND grn_client_ref = 'grn-1'`).run();
    assert.throws(() => db.prepare(`UPDATE local_grn_sync_outbox SET state = 'verified', remote_grn_id = 80,
      synced_at_millis = 10 WHERE scope = 'company-a' AND grn_client_ref = 'grn-1'`).run(), /retry transition is invalid/);
  } finally {
    db.close();
  }
});
