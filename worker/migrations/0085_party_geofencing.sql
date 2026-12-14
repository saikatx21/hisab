-- Company-scoped party locations used by the opt-in Android geofence flow.
-- A party location is a saved business address pin, not a salesperson track.
CREATE TABLE IF NOT EXISTS party_geofence_locations (
  company_id TEXT NOT NULL,
  party_id INTEGER NOT NULL REFERENCES parties(id) ON DELETE CASCADE,
  latitude_e7 INTEGER NOT NULL CHECK (latitude_e7 BETWEEN -900000000 AND 900000000),
  longitude_e7 INTEGER NOT NULL CHECK (longitude_e7 BETWEEN -1800000000 AND 1800000000),
  radius_m INTEGER NOT NULL DEFAULT 75 CHECK (radius_m BETWEEN 30 AND 500),
  capture_accuracy_m INTEGER NOT NULL CHECK (capture_accuracy_m BETWEEN 0 AND 1000),
  captured_at TEXT NOT NULL,
  updated_by INTEGER NOT NULL REFERENCES users(id),
  updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (company_id, party_id)
);

CREATE TABLE IF NOT EXISTS party_geofence_location_audit (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id TEXT NOT NULL,
  party_id INTEGER NOT NULL,
  actor_user_id INTEGER NOT NULL REFERENCES users(id),
  action TEXT NOT NULL CHECK (action IN ('create', 'update', 'delete')),
  old_latitude_e7 INTEGER,
  old_longitude_e7 INTEGER,
  old_radius_m INTEGER,
  old_capture_accuracy_m INTEGER,
  new_latitude_e7 INTEGER,
  new_longitude_e7 INTEGER,
  new_radius_m INTEGER,
  new_capture_accuracy_m INTEGER,
  changed_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_party_geofence_audit_company_party
  ON party_geofence_location_audit (company_id, party_id, changed_at);

-- Record the explicit in-app disclosure decision and the active sales shift.
-- Coordinates for the salesperson are never stored in this table.
CREATE TABLE IF NOT EXISTS party_geofence_user_state (
  company_id TEXT NOT NULL,
  user_id INTEGER NOT NULL REFERENCES users(id),
  policy_version TEXT,
  consented_at TEXT,
  revoked_at TEXT,
  shift_started_at TEXT,
  shift_expires_at TEXT,
  updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (company_id, user_id),
  CHECK (shift_expires_at IS NULL OR shift_started_at IS NOT NULL)
);

INSERT OR IGNORE INTO permissions (code, category, description, risk_level)
VALUES
  ('party.geofence.read', 'parties', 'Read saved party geofence locations', 'high'),
  ('party.geofence.write', 'parties', 'Save party geofence locations and consent state', 'high');

UPDATE roles
   SET permissions = json_insert(permissions, '$[#]', 'party.geofence.read')
 WHERE code = 'sales'
   AND json_valid(permissions)
   AND NOT EXISTS (
     SELECT 1 FROM json_each(roles.permissions) WHERE value = 'party.geofence.read'
   );
UPDATE roles
   SET permissions = json_insert(permissions, '$[#]', 'party.geofence.write')
 WHERE code = 'sales'
   AND json_valid(permissions)
   AND NOT EXISTS (
     SELECT 1 FROM json_each(roles.permissions) WHERE value = 'party.geofence.write'
   );
