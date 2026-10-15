-- Phase 5: direct permission overrides must follow the selected entity.
-- Legacy overrides remain global for the pre-entity user-management API.

CREATE TABLE IF NOT EXISTS auth_entity_user_permission_overrides (
  entity_id       INTEGER NOT NULL,
  user_id         INTEGER NOT NULL,
  permission_code TEXT    NOT NULL,
  effect          TEXT    NOT NULL CHECK (effect IN ('grant', 'revoke')),
  created_by      INTEGER,
  created_at      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (entity_id, user_id, permission_code),
  FOREIGN KEY (entity_id) REFERENCES auth_entities(id) ON DELETE CASCADE,
  FOREIGN KEY (user_id) REFERENCES auth_users(id) ON DELETE CASCADE,
  FOREIGN KEY (permission_code) REFERENCES auth_permissions(code)
);

CREATE INDEX IF NOT EXISTS auth_entity_user_permission_overrides_code_idx
  ON auth_entity_user_permission_overrides (entity_id, permission_code, effect);
