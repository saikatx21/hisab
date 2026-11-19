-- worker/migrations/0006_user_rbac_audit.sql
-- Phase 5: User Identity, RBAC, and Audit Trail (MCA 2023 compliance)
-- This is the compliance floor - prerequisite for all future features.

-- ---------------------------------------------------------------------------
-- Users table
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS users (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  username        TEXT NOT NULL UNIQUE,
  email           TEXT UNIQUE,
  -- bcrypt/argon2 hash, never plaintext
  password_hash   TEXT NOT NULL,
  full_name       TEXT NOT NULL DEFAULT '',
  role_id         INTEGER NOT NULL REFERENCES roles(id),
  -- MFA secret (base32), NULL if not enrolled
  mfa_secret      TEXT,
  -- Recovery codes (JSON array of hashed codes), NULL if none
  mfa_recovery    TEXT,
  -- For JWT refresh token rotation
  refresh_token_hash TEXT,
  refresh_token_expires TEXT,
  -- Account status
  is_active       INTEGER NOT NULL DEFAULT 1,
  -- Last login for security monitoring
  last_login_at   TEXT,
  -- Failed login attempts for lockout
  failed_logins   INTEGER NOT NULL DEFAULT 0,
  locked_until    TEXT,
  created_at      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ---------------------------------------------------------------------------
-- Roles table - predefined roles with permissions
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS roles (
  id          INTEGER PRIMARY KEY AUTOINCREMENT,
  code        TEXT NOT NULL UNIQUE,     -- 'owner', 'accountant', 'sales', 'inventory', 'auditor', 'admin'
  name        TEXT NOT NULL,
  description TEXT,
  -- JSON array of permission strings
  permissions TEXT NOT NULL DEFAULT '[]',
  is_system   INTEGER NOT NULL DEFAULT 0,  -- system roles cannot be deleted
  created_at  TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ---------------------------------------------------------------------------
-- Permissions reference table (for UI to show what each permission does)
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS permissions (
  code        TEXT PRIMARY KEY,          -- 'sales.create', 'reports.view', 'settings.write', etc.
  category    TEXT NOT NULL,             -- 'sales', 'purchases', 'inventory', 'reports', 'settings', 'users', 'audit'
  description TEXT NOT NULL,
  risk_level  TEXT NOT NULL DEFAULT 'low' -- 'low', 'medium', 'high', 'critical'
);

-- ---------------------------------------------------------------------------
-- Audit Log - immutable, append-only (MCA 2023 Rule 3(2))
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS audit_log (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  -- Who performed the action
  actor_id        INTEGER NOT NULL REFERENCES users(id),
  actor_username  TEXT NOT NULL,         -- denormalized for query performance
  -- What was done
  action          TEXT NOT NULL,         -- 'create', 'update', 'delete', 'login', 'logout', 'export', 'print', 'refund'
  -- What entity was affected
  entity_type     TEXT NOT NULL,         -- 'user', 'item', 'sale', 'purchase', 'credit_note', 'settings', 'party'
  entity_id       TEXT,                  -- primary key of affected entity (nullable for bulk actions)
  -- Before/after values (JSON)
  old_values      TEXT,                  -- JSON object, NULL for create
  new_values      TEXT,                  -- JSON object, NULL for delete
  -- Context
  ip_address      TEXT,
  user_agent      TEXT,
  request_id      TEXT,                  -- correlation ID for tracing
  -- Business date (for offline sales) - critical for GST period accuracy
  business_date   TEXT,
  -- Timestamp (server time, UTC)
  created_at      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Indexes for common audit queries
CREATE INDEX IF NOT EXISTS audit_log_actor_date_idx ON audit_log (actor_id, created_at);
CREATE INDEX IF NOT EXISTS audit_log_entity_idx ON audit_log (entity_type, entity_id);
CREATE INDEX IF NOT EXISTS audit_log_action_idx ON audit_log (action);
CREATE INDEX IF NOT EXISTS audit_log_business_date_idx ON audit_log (business_date);

-- ---------------------------------------------------------------------------
-- API Keys for programmatic access (webhooks, integrations)
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS api_keys (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  name            TEXT NOT NULL,         -- human-readable name
  key_hash        TEXT NOT NULL,         -- bcrypt hash of the key
  key_prefix      TEXT NOT NULL,         -- first 8 chars for identification
  role_id         INTEGER NOT NULL REFERENCES roles(id),
  -- Scopes as JSON array: ['sales.read', 'items.write', 'reports.read']
  scopes          TEXT NOT NULL DEFAULT '[]',
  -- Optional: restrict to specific IPs (CIDR notation, comma-separated)
  allowed_ips     TEXT,
  -- Expiry
  expires_at      TEXT,
  last_used_at    TEXT,
  is_active       INTEGER NOT NULL DEFAULT 1,
  created_by      INTEGER NOT NULL REFERENCES users(id),
  created_at      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS api_keys_prefix_idx ON api_keys (key_prefix);

-- ---------------------------------------------------------------------------
-- Sessions for web UI (optional, for server-rendered admin panel)
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS sessions (
  id              TEXT PRIMARY KEY,      -- UUID
  user_id         INTEGER NOT NULL REFERENCES users(id),
  ip_address      TEXT,
  user_agent      TEXT,
  csrf_token      TEXT,
  expires_at      TEXT NOT NULL,
  created_at      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS sessions_user_idx ON sessions (user_id);
CREATE INDEX IF NOT EXISTS sessions_expires_idx ON sessions (expires_at);

-- ---------------------------------------------------------------------------
-- Seed default roles and permissions
-- ---------------------------------------------------------------------------
-- Permissions
INSERT OR IGNORE INTO permissions (code, category, description, risk_level) VALUES
  -- Sales
  ('sales.create',      'sales',      'Create new sales invoices',                      'low'),
  ('sales.read',        'sales',      'View sales history and invoices',                'low'),
  ('sales.print',       'sales',      'Print/Share sales invoices',                     'low'),
  ('sales.refund',      'sales',      'Process refunds/credit notes',                   'medium'),
  -- Purchases
  ('purchases.create',  'purchases',  'Record purchase invoices',                       'low'),
  ('purchases.read',    'purchases',  'View purchase history',                          'low'),
  -- Inventory
  ('inventory.read',    'inventory',  'View stock levels and items',                    'low'),
  ('inventory.write',   'inventory',  'Add/edit items, opening stock, images',          'medium'),
  ('inventory.adjust',  'inventory',  'Stock adjustments, damage write-off',            'high'),
  -- Reports
  ('reports.view',      'reports',    'View financial reports (P&L, BS, TB)',           'low'),
  ('reports.export',    'reports',    'Export reports (CSV/PDF)',                       'medium'),
  ('reports.gstr',      'reports',    'Generate GSTR-1/3B JSON',                        'high'),
  -- Payments
  ('payments.read',     'payments',   'View payment receipts',                          'low'),
  ('payments.write',    'payments',   'Record receipts/payments, split payments',       'medium'),
  -- Parties
  ('parties.read',      'parties',    'View customer/vendor master',                    'low'),
  ('parties.write',     'parties',    'Create/edit parties, credit terms',              'medium'),
  -- Settings
  ('settings.read',     'settings',   'View shop settings',                             'low'),
  ('settings.write',    'settings',   'Modify shop settings (GST, series, etc.)',       'high'),
  -- Users & Audit
  ('users.read',        'users',      'View user list',                                 'medium'),
  ('users.write',       'users',      'Create/edit users, assign roles',                'high'),
  ('audit.read',        'audit',      'View audit log',                                 'medium'),
  ('audit.export',      'audit',      'Export audit log',                               'high'),
  -- Admin
  ('admin.all',         'admin',      'Full administrative access',                     'critical');

-- Roles (is_system = 1 means cannot be deleted)
INSERT OR IGNORE INTO roles (id, code, name, description, permissions, is_system) VALUES
  (1, 'owner',        'Business Owner',    'Full access to everything including user management and audit',
   '["sales.create","sales.read","sales.print","sales.refund","purchases.create","purchases.read","inventory.read","inventory.write","inventory.adjust","reports.view","reports.export","reports.gstr","payments.read","payments.write","parties.read","parties.write","settings.read","settings.write","users.read","users.write","audit.read","audit.export","admin.all"]', 1),
  (2, 'accountant',   'Accountant',        'Full financial access, reports, GST returns, but no user management',
   '["sales.read","sales.print","sales.refund","purchases.read","inventory.read","reports.view","reports.export","reports.gstr","payments.read","payments.write","parties.read","parties.write","settings.read","audit.read"]', 1),
  (3, 'sales',        'Sales Staff',       'Create sales, view own sales, basic inventory lookup',
   '["sales.create","sales.read","sales.print","inventory.read","parties.read"]', 1),
  (4, 'inventory',    'Inventory Staff',   'Manage items, stock, purchases, adjustments',
   '["sales.read","purchases.create","purchases.read","inventory.read","inventory.write","inventory.adjust","parties.read","parties.write"]', 1),
  (5, 'auditor',      'Auditor (Read-only)', 'Read-only access to all reports and audit log for compliance',
   '["sales.read","purchases.read","inventory.read","reports.view","reports.export","reports.gstr","payments.read","parties.read","settings.read","audit.read"]', 1),
  (6, 'admin',        'System Admin',      'Technical admin - user management, settings, but not financial data',
   '["settings.read","settings.write","users.read","users.write","audit.read"]', 1);

-- Default owner user (password will be set via env var on first deploy)
-- This is a placeholder - actual password must be set via admin setup
INSERT OR IGNORE INTO users (id, username, email, password_hash, full_name, role_id, is_active)
VALUES (1, 'owner', '', '$2b$12$placeholder_hash_replace_on_setup', 'Business Owner', 1, 1);

-- ---------------------------------------------------------------------------
-- Update existing document tables to reference users (actor_id already added in 0005)
-- ---------------------------------------------------------------------------
-- sales.actor_id and purchases.actor_id already reference users via 0005
-- credit_notes.actor_id already references users via 0005
-- Add created_by to items, parties, etc. when those tables are created

-- ---------------------------------------------------------------------------
-- Settings for auth configuration
-- ---------------------------------------------------------------------------
INSERT OR IGNORE INTO settings (key, value) VALUES
  ('jwt_secret',           ''),          -- Must be set in env, 32+ chars
  ('jwt_access_ttl_sec',   '900'),       -- 15 min access token
  ('jwt_refresh_ttl_days', '30'),        -- 30 day refresh token
  ('mfa_required_roles',   '["owner","accountant","admin"]'), -- JSON array of role codes
  ('max_failed_logins',    '5'),
  ('lockout_duration_min', '15'),
  ('session_ttl_hours',    '8'),
  ('audit_retention_days', '2555');      -- 7 years per Companies Act