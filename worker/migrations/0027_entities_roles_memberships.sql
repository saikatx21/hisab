-- Phase 5: in-app entity onboarding and entity-scoped roles.
--
-- A login account is global. An account may belong to multiple entities through
-- memberships; the selected entity is carried by the server-side session. The
-- client never selects a company by sending company_id to a financial route.

CREATE TABLE IF NOT EXISTS auth_permissions (
  code        TEXT PRIMARY KEY,
  description TEXT NOT NULL DEFAULT ''
);

INSERT OR IGNORE INTO auth_permissions (code, description) VALUES
  ('admin.all', 'Unrestricted entity administration'),
  ('inventory.read', 'Read inventory and catalog'),
  ('inventory.write', 'Change inventory and catalog'),
  ('sales.create', 'Create sales'),
  ('sales.read', 'Read sales history'),
  ('sales.print', 'Print sales documents'),
  ('sales.refund', 'Create sales refunds'),
  ('purchases.create', 'Create purchases'),
  ('purchases.return', 'Create purchase returns'),
  ('reports.view', 'View accounting reports'),
  ('reports.gstr', 'View GST reports'),
  ('settings.read', 'Read settings'),
  ('settings.write', 'Change settings'),
  ('compliance.read', 'Read e-invoice compliance evidence'),
  ('users.manage', 'Manage entity users'),
  ('roles.manage', 'Define and assign entity roles');

CREATE TABLE IF NOT EXISTS auth_entities (
  id          INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id  TEXT    NOT NULL UNIQUE,
  legal_name  TEXT    NOT NULL,
  created_by  INTEGER NOT NULL REFERENCES auth_users(id),
  is_active   INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  created_at  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (length(trim(company_id)) > 0),
  CHECK (length(trim(legal_name)) > 0)
);

CREATE TABLE IF NOT EXISTS auth_roles (
  id          INTEGER PRIMARY KEY AUTOINCREMENT,
  entity_id   INTEGER NOT NULL REFERENCES auth_entities(id) ON DELETE CASCADE,
  name        TEXT    NOT NULL,
  role_key    TEXT,
  is_system   INTEGER NOT NULL DEFAULT 0 CHECK (is_system IN (0, 1)),
  is_active   INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  created_by  INTEGER REFERENCES auth_users(id),
  created_at  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (entity_id, name)
);

CREATE TABLE IF NOT EXISTS auth_role_permissions (
  role_id        INTEGER NOT NULL REFERENCES auth_roles(id) ON DELETE CASCADE,
  permission_code TEXT    NOT NULL REFERENCES auth_permissions(code),
  created_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (role_id, permission_code)
);

CREATE TABLE IF NOT EXISTS auth_entity_memberships (
  entity_id   INTEGER NOT NULL REFERENCES auth_entities(id) ON DELETE CASCADE,
  user_id     INTEGER NOT NULL REFERENCES auth_users(id) ON DELETE CASCADE,
  role_id     INTEGER NOT NULL REFERENCES auth_roles(id),
  is_active   INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
  created_by  INTEGER REFERENCES auth_users(id),
  created_at  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (entity_id, user_id)
);

CREATE INDEX IF NOT EXISTS auth_entity_memberships_user_idx
  ON auth_entity_memberships (user_id, is_active, entity_id);

CREATE INDEX IF NOT EXISTS auth_roles_entity_idx
  ON auth_roles (entity_id, is_active, name);

CREATE INDEX IF NOT EXISTS auth_role_permissions_permission_idx
  ON auth_role_permissions (permission_code, role_id);

ALTER TABLE auth_sessions ADD COLUMN entity_id INTEGER REFERENCES auth_entities(id);

CREATE INDEX IF NOT EXISTS auth_sessions_entity_idx
  ON auth_sessions (entity_id, user_id, revoked_at);

CREATE UNIQUE INDEX IF NOT EXISTS auth_users_username_global_idx
  ON auth_users (username);
