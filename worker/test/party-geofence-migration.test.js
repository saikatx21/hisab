import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';

const migration = readFileSync(new URL('../migrations/0108_party_geofence_auth_users.sql', import.meta.url), 'utf8');

test('0108 moves new geofence identities to auth_users and preserves legacy attribution', () => {
  const db = new DatabaseSync(':memory:');
  try {
    db.exec(`
      PRAGMA foreign_keys = ON;
      CREATE TABLE auth_users (id INTEGER PRIMARY KEY, company_id TEXT NOT NULL);
      CREATE TABLE users (id INTEGER PRIMARY KEY);
      CREATE TABLE parties (id INTEGER PRIMARY KEY);
      INSERT INTO parties VALUES (3);
      INSERT INTO parties VALUES (4);
      INSERT INTO auth_users VALUES (7, 'company-a');
      INSERT INTO users VALUES (41);
      CREATE TABLE party_geofence_locations (
        company_id TEXT NOT NULL, party_id INTEGER NOT NULL REFERENCES parties(id) ON DELETE CASCADE,
        latitude_e7 INTEGER NOT NULL CHECK (latitude_e7 BETWEEN -900000000 AND 900000000),
        longitude_e7 INTEGER NOT NULL CHECK (longitude_e7 BETWEEN -1800000000 AND 1800000000),
        radius_m INTEGER NOT NULL DEFAULT 75 CHECK (radius_m BETWEEN 30 AND 500),
        capture_accuracy_m INTEGER NOT NULL CHECK (capture_accuracy_m BETWEEN 0 AND 1000),
        captured_at TEXT NOT NULL, updated_by INTEGER NOT NULL REFERENCES users(id),
        updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY (company_id, party_id)
      );
      CREATE TABLE party_geofence_location_audit (
        id INTEGER PRIMARY KEY AUTOINCREMENT, company_id TEXT NOT NULL, party_id INTEGER NOT NULL,
        actor_user_id INTEGER NOT NULL REFERENCES users(id),
        action TEXT NOT NULL CHECK (action IN ('create', 'update', 'delete')),
        old_latitude_e7 INTEGER, old_longitude_e7 INTEGER, old_radius_m INTEGER,
        old_capture_accuracy_m INTEGER, new_latitude_e7 INTEGER, new_longitude_e7 INTEGER,
        new_radius_m INTEGER, new_capture_accuracy_m INTEGER,
        changed_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
      );
      CREATE TABLE party_geofence_user_state (
        company_id TEXT NOT NULL, user_id INTEGER NOT NULL REFERENCES users(id),
        policy_version TEXT, consented_at TEXT, revoked_at TEXT, shift_started_at TEXT,
        shift_expires_at TEXT, updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
        PRIMARY KEY (company_id, user_id),
        CHECK (shift_expires_at IS NULL OR shift_started_at IS NOT NULL)
      );
      INSERT INTO party_geofence_locations
        (company_id, party_id, latitude_e7, longitude_e7, radius_m, capture_accuracy_m, captured_at, updated_by)
        VALUES ('company-a', 3, 185200000, 738500000, 75, 12, '2026-12-01T00:00:00Z', 41);
      INSERT INTO party_geofence_location_audit
        (company_id, party_id, actor_user_id, action) VALUES ('company-a', 3, 41, 'create');
      INSERT INTO party_geofence_user_state
        (company_id, user_id, policy_version, consented_at) VALUES ('company-a', 41, 'legacy-policy', '2026-12-01T00:00:00Z');
    `);

    db.exec(migration);

    const pin = db.prepare('SELECT updated_by, legacy_updated_by, latitude_e7 FROM party_geofence_locations').get();
    assert.equal(pin.updated_by, null);
    assert.equal(pin.legacy_updated_by, 41);
    assert.equal(pin.latitude_e7, 185200000);
    const audit = db.prepare('SELECT actor_user_id, legacy_actor_user_id FROM party_geofence_location_audit').get();
    assert.equal(audit.actor_user_id, null);
    assert.equal(audit.legacy_actor_user_id, 41);
    const state = db.prepare('SELECT user_id, legacy_user_id, policy_version FROM party_geofence_user_state').get();
    assert.equal(state.user_id, null);
    assert.equal(state.legacy_user_id, 41);
    assert.equal(state.policy_version, 'legacy-policy');

    db.prepare(`INSERT INTO party_geofence_locations
      (company_id, party_id, latitude_e7, longitude_e7, capture_accuracy_m, captured_at, updated_by)
      VALUES ('company-a', 3, 185200000, 738500000, 12, '2026-12-02T00:00:00Z', 7)
      ON CONFLICT(company_id, party_id) DO UPDATE SET updated_by = excluded.updated_by,
        legacy_updated_by = NULL, latitude_e7 = excluded.latitude_e7`).run();
    assert.equal(db.prepare('SELECT updated_by, legacy_updated_by FROM party_geofence_locations').get().updated_by, 7);
    assert.equal(db.prepare('SELECT legacy_updated_by FROM party_geofence_locations').get().legacy_updated_by, null);
    assert.throws(() => db.prepare(`INSERT INTO party_geofence_user_state
      (company_id, user_id, consented_at) VALUES ('company-a', 99, 'now')`).run(), /FOREIGN KEY/);
    assert.throws(() => db.prepare(`INSERT INTO party_geofence_locations
      (company_id, party_id, latitude_e7, longitude_e7, capture_accuracy_m, captured_at, updated_by)
      VALUES ('company-a', 4, 0, 0, 1, 'now', 99)`).run(), /FOREIGN KEY/);
  } finally {
    db.close();
  }
});
