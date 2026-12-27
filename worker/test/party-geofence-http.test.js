import assert from 'node:assert/strict';
import test from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';
import { hashSessionToken } from '../src/userauth.js';

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  sqlite.exec(`
    CREATE TABLE auth_users (
      id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, username TEXT NOT NULL,
      role TEXT NOT NULL, is_active INTEGER NOT NULL DEFAULT 1
    );
    CREATE TABLE auth_sessions (
      token_hash TEXT PRIMARY KEY, user_id INTEGER NOT NULL, company_id TEXT NOT NULL,
      expires_at TEXT NOT NULL, revoked_at TEXT
    );
    CREATE TABLE parties (
      id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, code TEXT NOT NULL,
      name TEXT NOT NULL, party_type TEXT NOT NULL, is_active INTEGER NOT NULL DEFAULT 1
    );
    CREATE TABLE party_geofence_locations (
      company_id TEXT NOT NULL, party_id INTEGER NOT NULL, latitude_e7 INTEGER NOT NULL,
      longitude_e7 INTEGER NOT NULL, radius_m INTEGER NOT NULL,
      capture_accuracy_m INTEGER NOT NULL, captured_at TEXT NOT NULL,
      updated_by INTEGER REFERENCES auth_users(id), legacy_updated_by INTEGER,
      updated_at TEXT NOT NULL, PRIMARY KEY(company_id, party_id),
      FOREIGN KEY(party_id) REFERENCES parties(id),
      CHECK(updated_by IS NOT NULL OR legacy_updated_by IS NOT NULL)
    );
    CREATE TABLE party_geofence_location_audit (
      id INTEGER PRIMARY KEY AUTOINCREMENT, company_id TEXT NOT NULL, party_id INTEGER NOT NULL,
      actor_user_id INTEGER REFERENCES auth_users(id), legacy_actor_user_id INTEGER, action TEXT NOT NULL,
      old_latitude_e7 INTEGER, old_longitude_e7 INTEGER, old_radius_m INTEGER,
      old_capture_accuracy_m INTEGER, new_latitude_e7 INTEGER, new_longitude_e7 INTEGER,
      new_radius_m INTEGER, new_capture_accuracy_m INTEGER, changed_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
      CHECK(actor_user_id IS NOT NULL OR legacy_actor_user_id IS NOT NULL)
    );
    CREATE TABLE party_geofence_user_state (
      id INTEGER PRIMARY KEY AUTOINCREMENT, company_id TEXT NOT NULL,
      user_id INTEGER REFERENCES auth_users(id), legacy_user_id INTEGER,
      policy_version TEXT, consented_at TEXT, revoked_at TEXT,
      shift_started_at TEXT, shift_expires_at TEXT, updated_at TEXT NOT NULL,
      UNIQUE(company_id, user_id), CHECK(user_id IS NOT NULL OR legacy_user_id IS NOT NULL),
      CHECK(shift_expires_at IS NULL OR shift_started_at IS NOT NULL)
    );
    CREATE TABLE audit_log (
      id INTEGER PRIMARY KEY AUTOINCREMENT, company_id TEXT NOT NULL,
      actor_user_id INTEGER, action TEXT NOT NULL, entity_type TEXT NOT NULL,
      entity_id TEXT, detail TEXT NOT NULL DEFAULT ''
    );
  `);
  t.after(() => sqlite.close());

  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { return sqlite.prepare(sql).get(...params) ?? null; },
      async run() { return sqlite.prepare(sql).run(...params); },
    };
  }
  const DB = {
    prepare: sql => statement(sql),
    async batch(statements) {
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const item of statements) results.push(await item.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) {
        sqlite.exec('ROLLBACK');
        throw error;
      }
    },
  };
  const env = { DB, COMPANY_ID: 'company-a', POS_ADMIN_TOKEN: 'legacy-admin' };
  async function session(role, userId, companyId = 'company-a') {
    const token = `${userId}`.padStart(64, '0');
    sqlite.prepare('INSERT INTO auth_users (id, company_id, username, role) VALUES (?, ?, ?, ?)')
      .run(userId, companyId, `user-${userId}`, role);
    sqlite.prepare('INSERT INTO auth_sessions (token_hash, user_id, company_id, expires_at) VALUES (?, ?, ?, ?)')
      .run(await hashSessionToken(token), userId, companyId, new Date(Date.now() + 60_000).toISOString());
    return token;
  }
  const call = (path, { token, method = 'GET', body } = {}) => worker.fetch(new Request(`https://worker.test${path}`, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  }), env);
  return { sqlite, call, session };
}

test('sales session can load and save customer geofence pins with audit attribution', async t => {
  const f = fixture(t);
  const token = await f.session('sales', 7);
  f.sqlite.prepare(`INSERT INTO parties (id, company_id, code, name, party_type)
    VALUES (3, 'company-a', 'C-3', 'Customer Three', 'customer')`).run();

  const listed = await f.call('/party-geofences', { token });
  assert.equal(listed.status, 200);
  assert.equal((await listed.json())[0].name, 'Customer Three');

  const saved = await f.call('/party-geofences/3', {
    token, method: 'PUT', body: { latitude: 18.52, longitude: 73.85, radius_m: 75, accuracy_m: 12 },
  });
  assert.equal(saved.status, 200, await saved.text());
  const row = f.sqlite.prepare('SELECT * FROM party_geofence_locations WHERE company_id = ? AND party_id = ?')
    .get('company-a', 3);
  assert.equal(row.latitude_e7, 185200000);
  assert.equal(row.longitude_e7, 738500000);
  assert.equal(row.updated_by, 7);
  assert.equal(row.legacy_updated_by, null);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM party_geofence_location_audit').get().n, 1);

  const consent = await f.call('/party-geofence-state', {
    token, method: 'POST', body: { action: 'consent', granted: true, policy_version: 'party-geofence-v1' },
  });
  const state = await consent.json();
  assert.equal(consent.status, 200, JSON.stringify(state));
  assert.equal(state.policy_version, 'party-geofence-v1');
  assert.ok(state.consented_at);
  assert.equal(f.sqlite.prepare('SELECT user_id, legacy_user_id FROM party_geofence_user_state').get().user_id, 7);
});

test('non-sales sessions cannot read party geofences', async t => {
  const f = fixture(t);
  const token = await f.session('accountant', 8);
  const response = await f.call('/party-geofences', { token });
  assert.equal(response.status, 403);
});
