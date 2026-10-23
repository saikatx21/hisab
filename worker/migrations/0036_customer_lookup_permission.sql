-- Entity-scoped read-only customer lookup. Apply before deploying the new
-- Sales role defaults. This changes permission data only, never financial rows.
-- Existing custom roles are deliberately not granted access. Per-user revokes
-- remain untouched and are still applied after the role baseline at runtime.

INSERT OR IGNORE INTO auth_permissions (code, description)
VALUES ('customers.read', 'Read active customer identifiers for credit checkout');

-- Record each newly backfilled role grant once. A null actor means this is a
-- reviewed migration, not an impersonated user action. D1 applies the migration
-- transactionally; tests also verify rollback if the grant insert fails.
INSERT INTO auth_audit_events (company_id, actor_user_id, action, before_json, after_json)
SELECT e.company_id, NULL, 'role.permission.migrated',
       json_object('role_id', r.id, 'permission', 'customers.read', 'granted', 0),
       json_object('role_id', r.id, 'permission', 'customers.read', 'granted', 1,
                   'migration', '0036_customer_lookup_permission.sql')
FROM auth_roles r
JOIN auth_entities e ON e.id = r.entity_id
WHERE r.is_system = 1 AND r.role_key = 'sales'
  AND NOT EXISTS (
    SELECT 1 FROM auth_role_permissions p
    WHERE p.role_id = r.id AND p.permission_code = 'customers.read'
  );

INSERT OR IGNORE INTO auth_role_permissions (role_id, permission_code)
SELECT id, 'customers.read' FROM auth_roles
WHERE is_system = 1 AND role_key = 'sales';
