-- Enrolled devices are explicit company-scoped actors for offline verification.
-- The signing key is public data; its private key stays in Android Keystore.
CREATE UNIQUE INDEX IF NOT EXISTS idx_auth_users_company_id_id
  ON auth_users (company_id, id);

CREATE TABLE IF NOT EXISTS offline_sync_devices (
  company_id        TEXT    NOT NULL,
  device_id         TEXT    NOT NULL
                    CHECK (length(device_id) = 64 AND device_id NOT GLOB '*[^0-9a-f]*'),
  user_id           INTEGER NOT NULL,
  public_key_spki   TEXT    NOT NULL
                    CHECK (length(public_key_spki) BETWEEN 1 AND 512),
  display_name      TEXT    NOT NULL DEFAULT ''
                    CHECK (length(display_name) <= 80),
  role              TEXT    NOT NULL
                    CHECK (role IN ('owner', 'admin', 'accountant', 'sales', 'inventory', 'auditor')),
  status            TEXT    NOT NULL DEFAULT 'pending'
                    CHECK (status IN ('pending', 'active', 'revoked')),
  is_primary_writer INTEGER NOT NULL DEFAULT 0
                    CHECK (is_primary_writer IN (0, 1)),
  assigned_by       INTEGER,
  created_at        TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at        TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  last_seen_at      TEXT,
  PRIMARY KEY (company_id, device_id),
  CHECK (is_primary_writer = 0 OR status = 'active'),
  FOREIGN KEY (company_id, user_id)
    REFERENCES auth_users (company_id, id) ON DELETE RESTRICT,
  FOREIGN KEY (company_id, assigned_by)
    REFERENCES auth_users (company_id, id) ON DELETE RESTRICT
);

CREATE INDEX IF NOT EXISTS idx_offline_sync_devices_company_status
  ON offline_sync_devices (company_id, status, created_at);

CREATE UNIQUE INDEX IF NOT EXISTS idx_offline_sync_devices_single_writer
  ON offline_sync_devices (company_id)
  WHERE status = 'active' AND is_primary_writer = 1;

CREATE TABLE IF NOT EXISTS offline_sync_device_events (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL,
  device_id     TEXT    NOT NULL,
  actor_user_id INTEGER NOT NULL,
  event_type    TEXT    NOT NULL
                CHECK (event_type IN ('enrolled', 'updated')),
  before_json   TEXT,
  after_json    TEXT    NOT NULL,
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (company_id, device_id)
    REFERENCES offline_sync_devices (company_id, device_id) ON DELETE RESTRICT,
  FOREIGN KEY (company_id, actor_user_id)
    REFERENCES auth_users (company_id, id) ON DELETE RESTRICT
);

CREATE INDEX IF NOT EXISTS idx_offline_sync_device_events_company_device
  ON offline_sync_device_events (company_id, device_id, created_at);

CREATE TRIGGER IF NOT EXISTS offline_sync_device_events_no_update
BEFORE UPDATE ON offline_sync_device_events
BEGIN
  SELECT RAISE(ABORT, 'offline device audit events are immutable');
END;

CREATE TRIGGER IF NOT EXISTS offline_sync_device_events_no_delete
BEFORE DELETE ON offline_sync_device_events
BEGIN
  SELECT RAISE(ABORT, 'offline device audit events are immutable');
END;
