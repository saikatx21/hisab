-- Link new party geofence activity to the active named-user identity.
-- Historical legacy user IDs are retained in dedicated columns because they
-- cannot safely be mapped to auth_users by numeric ID alone.

CREATE TABLE party_geofence_locations_auth (
  company_id TEXT NOT NULL,
  party_id INTEGER NOT NULL REFERENCES parties(id) ON DELETE CASCADE,
  latitude_e7 INTEGER NOT NULL CHECK (latitude_e7 BETWEEN -900000000 AND 900000000),
  longitude_e7 INTEGER NOT NULL CHECK (longitude_e7 BETWEEN -1800000000 AND 1800000000),
  radius_m INTEGER NOT NULL DEFAULT 75 CHECK (radius_m BETWEEN 30 AND 500),
  capture_accuracy_m INTEGER NOT NULL CHECK (capture_accuracy_m BETWEEN 0 AND 1000),
  captured_at TEXT NOT NULL,
  updated_by INTEGER REFERENCES auth_users(id),
  legacy_updated_by INTEGER,
  updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (company_id, party_id),
  CHECK (updated_by IS NOT NULL OR legacy_updated_by IS NOT NULL)
);

INSERT INTO party_geofence_locations_auth (
  company_id, party_id, latitude_e7, longitude_e7, radius_m,
  capture_accuracy_m, captured_at, updated_by, legacy_updated_by, updated_at
)
SELECT g.company_id, g.party_id, g.latitude_e7, g.longitude_e7, g.radius_m,
       g.capture_accuracy_m, g.captured_at,
       CASE WHEN EXISTS (
         SELECT 1 FROM auth_users u
          WHERE u.id = g.updated_by AND u.company_id = g.company_id
       ) THEN g.updated_by ELSE NULL END,
       CASE WHEN EXISTS (
         SELECT 1 FROM auth_users u
          WHERE u.id = g.updated_by AND u.company_id = g.company_id
       ) THEN NULL ELSE g.updated_by END,
       g.updated_at
  FROM party_geofence_locations g;

DROP TABLE party_geofence_locations;
ALTER TABLE party_geofence_locations_auth RENAME TO party_geofence_locations;

CREATE TABLE party_geofence_location_audit_auth (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  party_id INTEGER NOT NULL,
  actor_user_id INTEGER REFERENCES auth_users(id),
  legacy_actor_user_id INTEGER,
  action TEXT NOT NULL CHECK (action IN ('create', 'update', 'delete')),
  old_latitude_e7 INTEGER,
  old_longitude_e7 INTEGER,
  old_radius_m INTEGER,
  old_capture_accuracy_m INTEGER,
  new_latitude_e7 INTEGER,
  new_longitude_e7 INTEGER,
  new_radius_m INTEGER,
  new_capture_accuracy_m INTEGER,
  changed_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (actor_user_id IS NOT NULL OR legacy_actor_user_id IS NOT NULL)
);

INSERT INTO party_geofence_location_audit_auth (
  id, company_id, party_id, actor_user_id, legacy_actor_user_id, action,
  old_latitude_e7, old_longitude_e7, old_radius_m, old_capture_accuracy_m,
  new_latitude_e7, new_longitude_e7, new_radius_m, new_capture_accuracy_m, changed_at
)
SELECT a.id, a.company_id, a.party_id,
       CASE WHEN EXISTS (
         SELECT 1 FROM auth_users u
          WHERE u.id = a.actor_user_id AND u.company_id = a.company_id
       ) THEN a.actor_user_id ELSE NULL END,
       CASE WHEN EXISTS (
         SELECT 1 FROM auth_users u
          WHERE u.id = a.actor_user_id AND u.company_id = a.company_id
       ) THEN NULL ELSE a.actor_user_id END,
       a.action, a.old_latitude_e7, a.old_longitude_e7, a.old_radius_m,
       a.old_capture_accuracy_m, a.new_latitude_e7, a.new_longitude_e7,
       a.new_radius_m, a.new_capture_accuracy_m, a.changed_at
  FROM party_geofence_location_audit a;

DROP TABLE party_geofence_location_audit;
ALTER TABLE party_geofence_location_audit_auth RENAME TO party_geofence_location_audit;
CREATE INDEX idx_party_geofence_audit_company_party
  ON party_geofence_location_audit (company_id, party_id, changed_at);

CREATE TABLE party_geofence_user_state_auth (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  user_id INTEGER REFERENCES auth_users(id),
  legacy_user_id INTEGER,
  policy_version TEXT,
  consented_at TEXT,
  revoked_at TEXT,
  shift_started_at TEXT,
  shift_expires_at TEXT,
  updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (user_id IS NOT NULL OR legacy_user_id IS NOT NULL),
  CHECK (shift_expires_at IS NULL OR shift_started_at IS NOT NULL),
  UNIQUE (company_id, user_id)
);

INSERT INTO party_geofence_user_state_auth (
  company_id, user_id, legacy_user_id, policy_version, consented_at, revoked_at,
  shift_started_at, shift_expires_at, updated_at
)
SELECT s.company_id,
       CASE WHEN EXISTS (
         SELECT 1 FROM auth_users u
          WHERE u.id = s.user_id AND u.company_id = s.company_id
       ) THEN s.user_id ELSE NULL END,
       CASE WHEN EXISTS (
         SELECT 1 FROM auth_users u
          WHERE u.id = s.user_id AND u.company_id = s.company_id
       ) THEN NULL ELSE s.user_id END,
       s.policy_version, s.consented_at, s.revoked_at,
       s.shift_started_at, s.shift_expires_at, s.updated_at
  FROM party_geofence_user_state s;

DROP TABLE party_geofence_user_state;
ALTER TABLE party_geofence_user_state_auth RENAME TO party_geofence_user_state;
