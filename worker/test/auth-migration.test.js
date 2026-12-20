/**
 * Phase 5 migration 0018: assert the auth schema is created additively and that
 * applying the full chain (incl. 0018) posts nothing to the ledger.
 *
 * Auth is orthogonal to the double-entry engine: a login system must never
 * create a voucher. This guards that invariant and the table/index shape.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';

const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql', '0025_core_catalog_company_scope.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql', '0009_service_rate_cards.sql',
  '0010_projects_timesheets.sql', '0011_service_posting_foundation.sql',
  '0012_service_billing_gating.sql', '0013_service_invoices.sql',
  '0014_service_receipts.sql', '0015_tds_receipts_26as.sql',
  '0016_service_wip.sql', '0017_service_over_time.sql',
  '0018_auth_users_sessions.sql', '0069_auth_session_refresh_tokens.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0086_offline_sync_devices.sql',
];

function applied(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const name of migrations) {
    sqlite.exec(readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));
  }
  t.after(() => sqlite.close());
  return sqlite;
}

test('auth schema creates the user and session tables with their indexes', t => {
  const db = applied(t);
  const tables = db.prepare(
    "SELECT name FROM sqlite_master WHERE type='table' AND name IN ('auth_users','auth_sessions')",
  ).all().map(r => r.name).sort();
  assert.deepEqual(tables, ['auth_sessions', 'auth_users']);

  const indexes = db.prepare(
    "SELECT name FROM sqlite_master WHERE type='index' AND name LIKE 'idx_auth_%'",
  ).all().map(r => r.name).sort();
  assert.deepEqual(indexes, [
    'idx_auth_sessions_expiry', 'idx_auth_sessions_previous_refresh_token_hash',
    'idx_auth_sessions_refresh_token_hash', 'idx_auth_sessions_user',
    'idx_auth_users_company_id_id', 'idx_auth_users_company_username',
  ]);
  const sessionColumns = db.prepare('PRAGMA table_info(auth_sessions)').all().map(row => row.name);
  assert.ok(sessionColumns.includes('refresh_token_hash'));
  assert.ok(sessionColumns.includes('refresh_expires_at'));
  assert.ok(sessionColumns.includes('previous_refresh_token_hash'));
  assert.ok(sessionColumns.includes('previous_refresh_valid_until'));
});

test('username is unique per company but reusable across companies', t => {
  const db = applied(t);
  const ins = (company, user) => db.prepare(
    'INSERT INTO auth_users (company_id, username, password_hash) VALUES (?, ?, ?)',
  ).run(company, user, 'pbkdf2$sha256$1$a$b');
  ins('c1', 'owner');
  ins('c2', 'owner'); // same username, different company: allowed
  assert.throws(() => ins('c1', 'owner'), /UNIQUE|constraint/i);
});

test('role CHECK rejects an unknown role', t => {
  const db = applied(t);
  assert.throws(() => db.prepare(
    'INSERT INTO auth_users (company_id, username, password_hash, role) VALUES (?, ?, ?, ?)',
  ).run('c1', 'x', 'h', 'superuser'), /CHECK|constraint/i);
});

test('applying the chain with 0018 posts zero vouchers and voucher lines', t => {
  const db = applied(t);
  const vouchers = db.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n;
  const lines = db.prepare('SELECT COUNT(*) AS n FROM voucher_lines').get().n;
  assert.equal(vouchers, 0);
  assert.equal(lines, 0);
});

test('offline device assignments are tenant-bound and enforce one active writer per company', t => {
  const db = applied(t);
  const addUser = (company, username) => Number(db.prepare(
    'INSERT INTO auth_users (company_id, username, password_hash, role) VALUES (?, ?, ?, ?)',
  ).run(company, username, 'hash', 'admin').lastInsertRowid);
  const companyAAdmin = addUser('company-a', 'admin-a');
  const companyBAdmin = addUser('company-b', 'admin-b');
  const addDevice = (company, userId, deviceId, role = 'admin', status = 'active', writer = 0) => db.prepare(
    `INSERT INTO offline_sync_devices
       (company_id, user_id, device_id, public_key_spki, display_name, role, status, is_primary_writer)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
  ).run(company, userId, deviceId, 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE', 'Till', role, status, writer);

  addDevice('company-a', companyAAdmin, 'a'.repeat(64), 'admin', 'active', 1);
  addDevice('company-a', companyAAdmin, 'b'.repeat(64), 'sales', 'active', 0);
  assert.throws(() => addDevice('company-a', companyAAdmin, 'c'.repeat(64), 'admin', 'active', 1), /UNIQUE|constraint/i);
  addDevice('company-b', companyBAdmin, 'd'.repeat(64), 'admin', 'active', 1);

  db.prepare("UPDATE offline_sync_devices SET status = 'revoked', is_primary_writer = 0 WHERE company_id = ? AND device_id = ?")
    .run('company-a', 'a'.repeat(64));
  addDevice('company-a', companyAAdmin, 'e'.repeat(64), 'admin', 'active', 1);
  assert.throws(() => addDevice('company-a', companyBAdmin, 'f'.repeat(64)), /FOREIGN KEY|constraint/i);

  const eventId = Number(db.prepare(
    `INSERT INTO offline_sync_device_events
       (company_id, device_id, actor_user_id, event_type, after_json)
     VALUES (?, ?, ?, 'enrolled', '{}')`,
  ).run('company-a', 'e'.repeat(64), companyAAdmin).lastInsertRowid);
  assert.throws(() => db.prepare('UPDATE offline_sync_device_events SET after_json = ? WHERE id = ?').run('{"changed":true}', eventId), /immutable|constraint/i);
  assert.throws(() => db.prepare('DELETE FROM offline_sync_device_events WHERE id = ?').run(eventId), /immutable|constraint/i);
});

test('offline device registry rejects invalid keys, ids, roles and state values', t => {
  const db = applied(t);
  const userId = Number(db.prepare(
    'INSERT INTO auth_users (company_id, username, password_hash, role) VALUES (?, ?, ?, ?)',
  ).run('company-a', 'admin', 'hash', 'admin').lastInsertRowid);
  const insert = (deviceId, publicKey, role, status, writer) => db.prepare(
    `INSERT INTO offline_sync_devices
       (company_id, user_id, device_id, public_key_spki, role, status, is_primary_writer)
     VALUES (?, ?, ?, ?, ?, ?, ?)`,
  ).run('company-a', userId, deviceId, publicKey, role, status, writer);

  assert.throws(() => insert('not-a-sha256-id', 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE', 'admin', 'active', 0), /CHECK|constraint/i);
  assert.throws(() => insert('1'.repeat(64), '', 'admin', 'active', 0), /CHECK|constraint/i);
  assert.throws(() => insert('2'.repeat(64), 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE', 'superuser', 'active', 0), /CHECK|constraint/i);
  assert.throws(() => insert('3'.repeat(64), 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE', 'admin', 'deleted', 0), /CHECK|constraint/i);
  assert.throws(() => insert('4'.repeat(64), 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE', 'admin', 'active', 2), /CHECK|constraint/i);
});
