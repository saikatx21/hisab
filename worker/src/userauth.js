import { copyLegacySettingsToEntity } from './settings.js';

/**
 * Named-user authentication and revocable sessions.
 *
 * This is deliberately separate from auth.js: auth.js preserves the existing
 * till/admin token boundary while this module provides the user identity that
 * future permissions and audit records can use. Nothing here posts money.
 *
 * Password storage: PBKDF2-SHA-256, 100000 iterations, 16-byte salt, 32-byte
 * derived key. Cloudflare Workers currently reject higher PBKDF2 counts.
 * Session tokens are 32 random bytes represented as 64 lowercase hex chars;
 * only SHA-256(token) is stored in D1.
 */

export class AuthError extends Error {
  constructor(message, status = 400) {
    super(message);
    this.name = 'AuthError';
    this.status = status;
  }
}

// Permission names match requireAuth()/hasPermission() in auth.js.
// compliance.read is intentionally limited to owner/admin until the owner/CA
// approves a narrower compliance role.
export const ROLE_PERMISSIONS = {
  owner: ['admin.all'],
  admin: ['admin.all'],
  accountant: [
    'inventory.read', 'sales.read', 'sales.print', 'reports.view', 'reports.gstr',
    'settings.read',
  ],
  sales: ['inventory.read', 'sales.create', 'sales.print', 'customers.read'],
  inventory: ['inventory.read', 'inventory.write'],
  auditor: ['reports.view', 'reports.gstr', 'sales.read', 'inventory.read', 'settings.read'],
};

export const ROLES = Object.keys(ROLE_PERMISSIONS);
export const PERMISSION_CODES = [
  ...new Set([
    ...Object.values(ROLE_PERMISSIONS).flat(),
    'compliance.read', 'users.manage', 'roles.manage',
  ]),
];

export function permissionsForRole(role) {
  return ROLE_PERMISSIONS[role] ? [...ROLE_PERMISSIONS[role]] : [];
}

function validatePermissionCodes(codes) {
  if (!Array.isArray(codes)) throw new AuthError('permissions must be an array');
  const unique = [...new Set(codes)];
  if (unique.some(code => typeof code !== 'string' || !PERMISSION_CODES.includes(code))) {
    throw new AuthError(`permission must be one of: ${PERMISSION_CODES.join(', ')}`);
  }
  return unique;
}

export function validateUsername(username) {
  if (typeof username !== 'string') throw new AuthError('username must be a string');
  const value = username.trim();
  if (value.length < 3 || value.length > 32) {
    throw new AuthError('username must be 3-32 characters');
  }
  if (!/^[A-Za-z0-9._-]+$/.test(value)) {
    throw new AuthError('username may use only letters, digits, dot, underscore, hyphen');
  }
  return value;
}

export function validatePassword(password) {
  if (typeof password !== 'string') throw new AuthError('password must be a string');
  if (password.length < 8) throw new AuthError('password must be at least 8 characters');
  if (password.length > 200) throw new AuthError('password must be at most 200 characters');
  return password;
}

export function validateRole(role) {
  if (role === undefined || role === null) return 'sales';
  if (typeof role !== 'string' || !ROLES.includes(role)) {
    throw new AuthError(`role must be one of: ${ROLES.join(', ')}`);
  }
  return role;
}

const PBKDF2_ITERATIONS = 100000;
const PBKDF2_SALT_LEN = 16;
const PBKDF2_KEY_LEN = 32;
const MAX_FAILED_ATTEMPTS = 5;
const LOCK_MINUTES = 15;
const SESSION_TTL_HOURS = 12;

const b64 = bytes => btoa(String.fromCharCode(...bytes));
const unb64 = value => Uint8Array.from(atob(value), c => c.charCodeAt(0));

async function pbkdf2(password, salt, iterations) {
  const key = await crypto.subtle.importKey(
    'raw', new TextEncoder().encode(password), { name: 'PBKDF2' }, false, ['deriveBits'],
  );
  const bits = await crypto.subtle.deriveBits(
    { name: 'PBKDF2', salt, iterations, hash: 'SHA-256' },
    key,
    PBKDF2_KEY_LEN * 8,
  );
  return new Uint8Array(bits);
}

export async function hashPassword(password) {
  validatePassword(password);
  const salt = crypto.getRandomValues(new Uint8Array(PBKDF2_SALT_LEN));
  const hash = await pbkdf2(password, salt, PBKDF2_ITERATIONS);
  return `pbkdf2$sha256$${PBKDF2_ITERATIONS}$${b64(salt)}$${b64(hash)}`;
}

function timingSafeEqual(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}

export async function verifyPassword(password, storedHash) {
  if (typeof password !== 'string' || typeof storedHash !== 'string') return false;
  const parts = storedHash.split('$');
  if (parts.length !== 5 || parts[0] !== 'pbkdf2' || parts[1] !== 'sha256') return false;
  const iterations = Number(parts[2]);
  if (!Number.isInteger(iterations) || iterations <= 0) return false;

  let salt;
  let expected;
  try {
    salt = unb64(parts[3]);
    expected = unb64(parts[4]);
  } catch {
    return false;
  }
  const actual = await pbkdf2(password, salt, iterations);
  return timingSafeEqual(actual, expected);
}

export function generateSessionToken() {
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  return [...bytes].map(byte => byte.toString(16).padStart(2, '0')).join('');
}

export async function hashSessionToken(token) {
  const digest = await crypto.subtle.digest(
    'SHA-256', new TextEncoder().encode(token),
  );
  return [...new Uint8Array(digest)]
    .map(byte => byte.toString(16).padStart(2, '0'))
    .join('');
}

export async function createUser(db, {
  companyId = 'default', username, password, role, displayName = '', actorId = null,
  statements = null,
}) {
  const value = validateUsername(username);
  validatePassword(password);
  const existing = await db.prepare(
    'SELECT COUNT(*) AS n FROM auth_users WHERE company_id = ?',
  ).bind(companyId).first();
  const isFirst = (existing?.n ?? 0) === 0;
  const finalRole = isFirst ? 'owner' : validateRole(role);

  const duplicate = await db.prepare(
    'SELECT id FROM auth_users WHERE username = ?',
  ).bind(value).first();
  if (duplicate) throw new AuthError('username already exists', 409);

  const passwordHash = await hashPassword(password);
  const display = String(displayName ?? '');
  const insert = db.prepare(
    `INSERT INTO auth_users
       (company_id, username, password_hash, role, display_name, actor_id)
      VALUES (?, ?, ?, ?, ?, ?)`,
  ).bind(companyId, value, passwordHash, finalRole, display, actorId);
  if (statements) {
    statements.push(insert);
    return { id: null, companyId, username: value, role: finalRole, displayName: display, isFirst };
  }
  const result = await insert.run();
  const id = Number(result?.lastInsertRowid ?? result?.meta?.last_row_id ?? 0);
  return { id, companyId, username: value, role: finalRole, displayName: display, isFirst };
}

export const UNASSIGNED_COMPANY = '__unassigned__';

const ENTITY_SYSTEM_ROLES = ['owner', 'admin', 'accountant', 'sales', 'inventory', 'auditor'];

export async function createEntity(db, { ownerUserId, legalName }) {
  if (typeof legalName !== 'string' || legalName.trim().length < 2 || legalName.trim().length > 160) {
    throw new AuthError('entity name must be 2-160 characters');
  }
  const companyId = `entity-${crypto.randomUUID()}`;
  const entityResult = await db.prepare(
    `INSERT INTO auth_entities (company_id, legal_name, created_by)
     VALUES (?, ?, ?)`,
  ).bind(companyId, legalName.trim(), ownerUserId).run();
  const entityId = Number(entityResult?.lastInsertRowid ?? entityResult?.meta?.last_row_id ?? 0);
  if (!entityId) throw new AuthError('entity could not be created', 500);

  let ownerRoleId = null;
  for (const roleKey of ENTITY_SYSTEM_ROLES) {
    const roleResult = await db.prepare(
      `INSERT INTO auth_roles (entity_id, name, role_key, is_system, created_by)
       VALUES (?, ?, ?, 1, ?)`,
    ).bind(entityId, roleKey[0].toUpperCase() + roleKey.slice(1), roleKey, ownerUserId).run();
    const roleId = Number(roleResult?.lastInsertRowid ?? roleResult?.meta?.last_row_id ?? 0);
    if (roleKey === 'owner') ownerRoleId = roleId;
    const permissions = permissionsForRole(roleKey);
    if (permissions.length) {
      await db.batch(permissions.map(permission => db.prepare(
        `INSERT INTO auth_role_permissions (role_id, permission_code)
         VALUES (?, ?)`,
      ).bind(roleId, permission)));
    }
  }
  await db.prepare(
    `INSERT INTO auth_entity_memberships (entity_id, user_id, role_id, created_by)
     VALUES (?, ?, ?, ?)`,
  ).bind(entityId, ownerUserId, ownerRoleId, ownerUserId).run();
  await db.prepare(
    `UPDATE auth_users SET company_id = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?`,
  ).bind(companyId, ownerUserId).run();
  await copyLegacySettingsToEntity(db, companyId);
  return { id: entityId, company_id: companyId, legal_name: legalName.trim(), role: 'owner' };
}

export async function listEntitiesForUser(db, userId) {
  const { results } = await db.prepare(
    `SELECT e.id, e.company_id, e.legal_name, e.is_active,
            r.id AS role_id, r.name AS role_name, r.role_key
       FROM auth_entity_memberships m
       JOIN auth_entities e ON e.id = m.entity_id AND e.is_active = 1
       JOIN auth_roles r ON r.id = m.role_id AND r.is_active = 1
      WHERE m.user_id = ? AND m.is_active = 1
      ORDER BY e.legal_name COLLATE NOCASE, e.id`,
  ).bind(userId).all();
  return results;
}

export async function selectEntity(db, { userId, sessionTokenHash, entityId }) {
  const entity = await db.prepare(
    `SELECT e.id, e.company_id, e.legal_name, r.name AS role_name, r.role_key
       FROM auth_entity_memberships m
       JOIN auth_entities e ON e.id = m.entity_id AND e.is_active = 1
       JOIN auth_roles r ON r.id = m.role_id AND r.is_active = 1
      WHERE m.user_id = ? AND m.entity_id = ? AND m.is_active = 1`,
  ).bind(userId, entityId).first();
  if (!entity) throw new AuthError('entity not found or access denied', 404);
  await db.prepare(
    `UPDATE auth_sessions SET entity_id = ?, company_id = ?
      WHERE token_hash = ? AND user_id = ?`,
  ).bind(entity.id, entity.company_id, sessionTokenHash, userId).run();
  return entity;
}

export async function listEntityRoles(db, entityId) {
  const { results } = await db.prepare(
    `SELECT r.id, r.name, r.role_key, r.is_system, r.is_active,
            GROUP_CONCAT(rp.permission_code) AS permission_codes
       FROM auth_roles r
       LEFT JOIN auth_role_permissions rp ON rp.role_id = r.id
      WHERE r.entity_id = ?
      GROUP BY r.id
      ORDER BY r.is_system DESC, r.name COLLATE NOCASE`,
  ).bind(entityId).all();
  return results.map(role => ({
    ...role,
    permissions: role.permission_codes ? role.permission_codes.split(',') : [],
    permission_codes: undefined,
  }));
}

export async function createEntityRole(db, {
  entityId, actorUserId, name, permissions, auditStatements = null,
}) {
  if (typeof name !== 'string' || name.trim().length < 2 || name.trim().length > 80) {
    throw new AuthError('role name must be 2-80 characters');
  }
  const codes = validatePermissionCodes(permissions);
  const duplicate = await db.prepare(
    'SELECT id FROM auth_roles WHERE entity_id = ? AND name = ?',
  ).bind(entityId, name.trim()).first();
  if (duplicate) throw new AuthError('role name already exists', 409);
  if (codes.includes('admin.all')) throw new AuthError('custom roles cannot grant admin.all', 403);
  const roleName = name.trim();
  const roleInsert = db.prepare(
    `INSERT INTO auth_roles (entity_id, name, is_system, created_by)
     VALUES (?, ?, 0, ?)`,
  ).bind(entityId, roleName, actorUserId);
  const statements = [roleInsert];
  statements.push(...codes.map(permission => db.prepare(
    `INSERT INTO auth_role_permissions (role_id, permission_code)
     VALUES ((SELECT id FROM auth_roles WHERE entity_id = ? AND name = ?), ?)`,
  ).bind(entityId, roleName, permission)));
  if (auditStatements?.length) statements.push(...auditStatements);
  await db.batch(statements);
  const role = await db.prepare(
    `SELECT id FROM auth_roles
      WHERE entity_id = ? AND name = ?
      ORDER BY id DESC LIMIT 1`,
  ).bind(entityId, roleName).first();
  if (!role) throw new AuthError('role could not be created', 500);
  return { id: role.id, entity_id: entityId, name: roleName, permissions: codes, is_system: 0 };
}

export async function setEntityRolePermissions(db, {
  entityId, roleId, permissions, auditStatements = null,
}) {
  const role = await db.prepare(
    `SELECT id, name, is_system FROM auth_roles WHERE id = ? AND entity_id = ?`,
  ).bind(roleId, entityId).first();
  if (!role) throw new AuthError('role not found', 404);
  if (role.is_system) throw new AuthError('system roles cannot be edited', 409);
  const codes = validatePermissionCodes(permissions);
  if (codes.includes('admin.all')) throw new AuthError('custom roles cannot grant admin.all', 403);
  const statements = [db.prepare('DELETE FROM auth_role_permissions WHERE role_id = ?').bind(roleId)];
  statements.push(...codes.map(permission => db.prepare(
    `INSERT INTO auth_role_permissions (role_id, permission_code) VALUES (?, ?)`,
  ).bind(roleId, permission)));
  if (auditStatements?.length) statements.push(...auditStatements);
  await db.batch(statements);
  return { id: roleId, entity_id: entityId, name: role.name, permissions: codes };
}

export async function listEntityUsers(db, entityId) {
  const { results } = await db.prepare(
    `SELECT u.id, u.username, u.display_name, u.is_active,
            r.id AS role_id, r.name AS role_name, r.role_key
       FROM auth_entity_memberships m
       JOIN auth_users u ON u.id = m.user_id
       JOIN auth_roles r ON r.id = m.role_id
      WHERE m.entity_id = ?
      ORDER BY u.username COLLATE NOCASE, u.id`,
  ).bind(entityId).all();
  return Promise.all(results.map(async user => ({
    ...user,
    permission_overrides: await db.prepare(
      `SELECT permission_code, effect
         FROM auth_entity_user_permission_overrides
        WHERE entity_id = ? AND user_id = ?
        ORDER BY permission_code`,
    ).bind(entityId, user.id).all().then(result => result.results),
  })));
}

export async function addUserToEntity(db, {
  entityId, actorUserId, userId, username = null, roleId, auditStatements = null,
  mutationStatements = null,
}) {
  const role = await db.prepare(
    'SELECT id FROM auth_roles WHERE id = ? AND entity_id = ? AND is_active = 1',
  ).bind(roleId, entityId).first();
  if (!role) throw new AuthError('role not found', 404);
  if (userId === null || userId === undefined) {
    if (typeof username !== 'string' || !username) throw new AuthError('user not found', 404);
  } else {
    const user = await db.prepare('SELECT id FROM auth_users WHERE id = ?').bind(userId).first();
    if (!user) throw new AuthError('user not found', 404);
  }
  const membership = userId === null || userId === undefined
    ? db.prepare(
      `INSERT INTO auth_entity_memberships (entity_id, user_id, role_id, created_by)
       SELECT ?, id, ?, ? FROM auth_users WHERE username = ?
       ON CONFLICT(entity_id, user_id) DO UPDATE SET role_id = excluded.role_id,
          is_active = 1, updated_at = CURRENT_TIMESTAMP`,
    ).bind(entityId, roleId, actorUserId, username)
    : db.prepare(
      `INSERT INTO auth_entity_memberships (entity_id, user_id, role_id, created_by)
       VALUES (?, ?, ?, ?)
       ON CONFLICT(entity_id, user_id) DO UPDATE SET role_id = excluded.role_id,
          is_active = 1, updated_at = CURRENT_TIMESTAMP`,
    ).bind(entityId, userId, roleId, actorUserId);
  const statements = [membership];
  if (auditStatements?.length) statements.push(...auditStatements);
  if (mutationStatements) mutationStatements.push(...statements);
  else await db.batch(statements);
  return { entity_id: entityId, user_id: userId, role_id: roleId };
}

export async function authenticateLogin(db, {
  companyId = 'default', username, password, nowMs = Date.now(),
}) {
  const unauthorized = () => new AuthError('invalid username or password', 401);
  if (typeof username !== 'string' || typeof password !== 'string') throw unauthorized();

  const user = companyId === null
    ? await db.prepare('SELECT * FROM auth_users WHERE username = ?')
      .bind(username.trim()).first()
    : await db.prepare(
      'SELECT * FROM auth_users WHERE company_id = ? AND username = ?',
    ).bind(companyId, username.trim()).first();
  if (!user) throw unauthorized();
  if (user.is_active !== 1) throw new AuthError('account is disabled', 403);
  if (user.locked_until && Date.parse(user.locked_until) > nowMs) {
    throw new AuthError('account is temporarily locked', 403);
  }

  const valid = await verifyPassword(password, user.password_hash);
  if (!valid) {
    const attempts = (user.failed_attempts ?? 0) + 1;
    const lockedUntil = attempts >= MAX_FAILED_ATTEMPTS
      ? new Date(nowMs + LOCK_MINUTES * 60 * 1000).toISOString()
      : null;
    await db.prepare(
      `UPDATE auth_users
          SET failed_attempts = ?, locked_until = ?, updated_at = CURRENT_TIMESTAMP
        WHERE id = ?`,
    ).bind(attempts, lockedUntil, user.id).run();
    throw unauthorized();
  }

  if ((user.failed_attempts ?? 0) !== 0 || user.locked_until) {
    await db.prepare(
      `UPDATE auth_users
          SET failed_attempts = 0, locked_until = NULL, updated_at = CURRENT_TIMESTAMP
        WHERE id = ?`,
    ).bind(user.id).run();
  }

  return {
    id: user.id,
    companyId: user.company_id,
    username: user.username,
    role: user.role,
    displayName: user.display_name ?? '',
  };
}

export async function createSession(db, {
  userId, companyId = 'default', ipAddress = null, userAgent = null,
  entityId = null, nowMs = Date.now(), ttlHours = SESSION_TTL_HOURS,
}) {
  const token = generateSessionToken();
  const tokenHash = await hashSessionToken(token);
  const expiresAt = new Date(nowMs + ttlHours * 3600 * 1000).toISOString();
  await db.prepare(
    `INSERT INTO auth_sessions
       (token_hash, user_id, company_id, entity_id, expires_at, ip_address, user_agent)
     VALUES (?, ?, ?, ?, ?, ?, ?)`,
  ).bind(tokenHash, userId, companyId, entityId, expiresAt, ipAddress, userAgent).run();
  return { token, expiresAt };
}

export async function resolveSession(db, token, nowMs = Date.now(), companyId = null) {
  if (typeof token !== 'string' || !/^[0-9a-f]{64}$/.test(token)) return null;
  const tokenHash = await hashSessionToken(token);
  const query = companyId === null
    ? `SELECT s.user_id, s.company_id, s.entity_id, s.expires_at, s.revoked_at,
              u.username, u.role, u.is_active,
              m.role_id, m.is_active AS membership_active,
              r.name AS entity_role_name, r.role_key AS entity_role_key, r.is_active AS role_active
         FROM auth_sessions s
         JOIN auth_users u ON u.id = s.user_id
         LEFT JOIN auth_entity_memberships m
           ON m.user_id = s.user_id AND m.entity_id = s.entity_id
          AND m.is_active = 1
         LEFT JOIN auth_roles r ON r.id = m.role_id AND r.is_active = 1
        WHERE s.token_hash = ?`
    : `SELECT s.user_id, s.company_id, s.entity_id, s.expires_at, s.revoked_at,
              u.username, u.role, u.is_active,
              m.role_id, m.is_active AS membership_active,
              r.name AS entity_role_name, r.role_key AS entity_role_key, r.is_active AS role_active
         FROM auth_sessions s
         JOIN auth_users u ON u.id = s.user_id
         LEFT JOIN auth_entity_memberships m
           ON m.user_id = s.user_id AND m.entity_id = s.entity_id
          AND m.is_active = 1
         LEFT JOIN auth_roles r ON r.id = m.role_id AND r.is_active = 1
        WHERE s.token_hash = ? AND s.company_id = ?`;
  const row = companyId === null
    ? await db.prepare(query).bind(tokenHash).first()
    : await db.prepare(query).bind(tokenHash, companyId).first();
  if (!row || row.revoked_at || row.is_active !== 1) return null;
  if (!row.expires_at || Date.parse(row.expires_at) <= nowMs) return null;

  if (row.entity_id && (!row.membership_active || !row.role_id || row.role_active !== 1)) return null;
  const baseline = new Set(row.entity_id && !row.role_id ? permissionsForRole(row.role) : []);
  if (row.role_id) {
    const { results: rolePermissions } = await db.prepare(
      `SELECT permission_code FROM auth_role_permissions WHERE role_id = ?`,
    ).bind(row.role_id).all();
    for (const permission of rolePermissions) baseline.add(permission.permission_code);
  }
  const { results: overrides } = await db.prepare(
    `SELECT permission_code, effect
       FROM ${row.entity_id ? 'auth_entity_user_permission_overrides' : 'auth_user_permission_overrides'}
      WHERE ${row.entity_id ? 'entity_id = ? AND ' : ''}user_id = ?`,
  ).bind(...(row.entity_id ? [row.entity_id, row.user_id] : [row.user_id])).all();
  for (const override of overrides) {
    if (override.effect === 'grant') baseline.add(override.permission_code);
    else baseline.delete(override.permission_code);
  }

  return {
    userId: row.user_id,
    username: row.username,
    companyId: row.entity_id ? row.company_id : null,
    entityId: row.entity_id ?? null,
    role: row.entity_role_key || row.entity_role_name || row.role,
    permissions: [...baseline],
    authType: 'session',
  };
}

export async function listUsers(db, companyId) {
  const { results } = await db.prepare(
    `SELECT id, username, role, display_name, is_active, failed_attempts,
            locked_until, created_at, updated_at
       FROM auth_users
      WHERE company_id = ?
      ORDER BY username COLLATE NOCASE, id`,
  ).bind(companyId).all();
  return Promise.all(results.map(async user => ({
    ...user,
    permissions: await effectivePermissions(db, user.id, user.role),
    permission_overrides: await db.prepare(
      `SELECT permission_code, effect
         FROM auth_user_permission_overrides
        WHERE user_id = ?
        ORDER BY permission_code`,
    ).bind(user.id).all().then(result => result.results),
  })));
}

async function effectivePermissions(db, userId, role) {
  const permissions = new Set(permissionsForRole(role));
  const { results } = await db.prepare(
    `SELECT permission_code, effect
       FROM auth_user_permission_overrides
      WHERE user_id = ?`,
  ).bind(userId).all();
  for (const override of results) {
    if (override.effect === 'grant') permissions.add(override.permission_code);
    else permissions.delete(override.permission_code);
  }
  return [...permissions];
}

export async function updateUser(db, {
  companyId, userId, actorRole, role, displayName, isActive, mutationStatements = null,
}) {
  const current = await db.prepare(
    `SELECT id, company_id, username, role, display_name, is_active
       FROM auth_users
      WHERE id = ? AND company_id = ?`,
  ).bind(userId, companyId).first();
  if (!current) throw new AuthError('user not found', 404);
  const nextRole = role === undefined ? current.role : validateRole(role);
  const nextActive = isActive === undefined ? current.is_active : (isActive ? 1 : 0);
  const nextDisplay = displayName === undefined ? current.display_name : String(displayName);

  if (actorRole !== 'owner' && (nextRole === 'owner' || nextRole === 'admin' ||
      current.role === 'owner' || current.role === 'admin')) {
    throw new AuthError('only an owner may change owner/admin access', 403);
  }
  if (current.role === 'owner' && current.is_active === 1 && nextActive === 0) {
    const activeOwners = await db.prepare(
      `SELECT COUNT(*) AS n FROM auth_users
        WHERE company_id = ? AND role = 'owner' AND is_active = 1`,
    ).bind(companyId).first();
    if ((activeOwners?.n ?? 0) <= 1) {
      throw new AuthError('the company must retain an active owner', 409);
    }
  }

  const update = db.prepare(
    `UPDATE auth_users
        SET role = ?, display_name = ?, is_active = ?, updated_at = CURRENT_TIMESTAMP
      WHERE id = ? AND company_id = ?`,
  ).bind(nextRole, nextDisplay, nextActive, userId, companyId);
  if (mutationStatements) mutationStatements.push(update);
  else await update.run();
  return {
    id: current.id,
    username: current.username,
    role: nextRole,
    display_name: nextDisplay,
    is_active: nextActive,
    permissions: await effectivePermissions(db, userId, nextRole),
  };
}

export async function setUserPermissionOverrides(db, {
  companyId, entityId = null, userId, actorUserId, actorRole, grants = [], revokes = [],
  auditStatements = null,
}) {
  const target = entityId
    ? await db.prepare(
      `SELECT u.id, r.id AS role_id, r.role_key AS role
         FROM auth_entity_memberships m
         JOIN auth_users u ON u.id = m.user_id
         JOIN auth_roles r ON r.id = m.role_id
        WHERE m.entity_id = ? AND m.user_id = ? AND m.is_active = 1 AND r.is_active = 1`,
    ).bind(entityId, userId).first()
    : await db.prepare(
      'SELECT id, role FROM auth_users WHERE id = ? AND company_id = ?',
    ).bind(userId, companyId).first();
  if (!target) throw new AuthError('user not found', 404);
  const grantCodes = validatePermissionCodes(grants);
  const revokeCodes = validatePermissionCodes(revokes);
  if (grantCodes.includes('admin.all') || revokeCodes.includes('admin.all')) {
    if (actorRole !== 'owner') throw new AuthError('only an owner may change admin.all', 403);
  }
  const overlap = grantCodes.filter(code => revokeCodes.includes(code));
  if (overlap.length) throw new AuthError('a permission cannot be both granted and revoked', 400);

  const table = entityId ? 'auth_entity_user_permission_overrides' : 'auth_user_permission_overrides';
  const scope = entityId ? 'entity_id = ? AND user_id = ?' : 'user_id = ?';
  const scopeValues = entityId ? [entityId, userId] : [userId];
  const statements = [db.prepare(
    `DELETE FROM ${table} WHERE ${scope}`,
  ).bind(...scopeValues)];
  for (const code of grantCodes) {
    statements.push(db.prepare(
      `INSERT INTO ${table}
         (${entityId ? 'entity_id, ' : ''}user_id, permission_code, effect, created_by)
       VALUES (${entityId ? '?, ' : ''}?, ?, 'grant', ?)`,
    ).bind(...(entityId ? [entityId, userId, code, actorUserId] : [userId, code, actorUserId])));
  }
  for (const code of revokeCodes) {
    statements.push(db.prepare(
      `INSERT INTO ${table}
         (${entityId ? 'entity_id, ' : ''}user_id, permission_code, effect, created_by)
       VALUES (${entityId ? '?, ' : ''}?, ?, 'revoke', ?)`,
    ).bind(...(entityId ? [entityId, userId, code, actorUserId] : [userId, code, actorUserId])));
  }
  if (auditStatements?.length) statements.push(...auditStatements);
  await db.batch(statements);
  return {
    user_id: userId,
    grants: grantCodes,
    revokes: revokeCodes,
    permissions: entityId
      ? await effectiveEntityPermissions(db, entityId, userId, target.role_id, target.role)
      : await effectivePermissions(db, userId, target.role),
  };
}

async function effectiveEntityPermissions(db, entityId, userId, roleId, roleKey) {
  const permissions = new Set();
  if (roleId) {
    const { results: rolePermissions } = await db.prepare(
      'SELECT permission_code FROM auth_role_permissions WHERE role_id = ?',
    ).bind(roleId).all();
    for (const permission of rolePermissions) permissions.add(permission.permission_code);
  } else {
    for (const permission of permissionsForRole(roleKey)) permissions.add(permission);
  }
  const { results } = await db.prepare(
    `SELECT permission_code, effect
       FROM auth_entity_user_permission_overrides
      WHERE entity_id = ? AND user_id = ?`,
  ).bind(entityId, userId).all();
  for (const override of results) {
    if (override.effect === 'grant') permissions.add(override.permission_code);
    else permissions.delete(override.permission_code);
  }
  return [...permissions];
}

export async function revokeUserSessions(db, { companyId, entityId = null, userId, nowMs = Date.now() }) {
  const result = entityId
    ? await db.prepare(
      `UPDATE auth_sessions SET revoked_at = ?
        WHERE entity_id = ? AND user_id = ? AND revoked_at IS NULL`,
    ).bind(new Date(nowMs).toISOString(), entityId, userId).run()
    : await db.prepare(
      `UPDATE auth_sessions SET revoked_at = ?
        WHERE company_id = ? AND user_id = ? AND revoked_at IS NULL`,
    ).bind(new Date(nowMs).toISOString(), companyId, userId).run();
  return Number(result?.meta?.changes ?? result?.changes ?? 0);
}

export function authAuditStatement(db, {
  companyId, actorUserId = null, action, targetUserId = null, before = null, after = null,
}) {
  return db.prepare(
    `INSERT INTO auth_audit_events
       (company_id, actor_user_id, action, target_user_id, before_json, after_json)
     VALUES (?, ?, ?, ?, ?, ?)`,
  ).bind(
    companyId,
    actorUserId,
    action,
    targetUserId,
    before === null ? null : JSON.stringify(before),
    after === null ? null : JSON.stringify(after),
  );
}

export async function recordAuthAudit(db, details) {
  await authAuditStatement(db, details).run();
}

export async function revokeSession(db, token, nowMs = Date.now(), companyId = null) {
  if (typeof token !== 'string' || !/^[0-9a-f]{64}$/.test(token)) return false;
  const tokenHash = await hashSessionToken(token);
  const query = companyId === null
    ? `UPDATE auth_sessions
          SET revoked_at = ?
        WHERE token_hash = ? AND revoked_at IS NULL`
    : `UPDATE auth_sessions
          SET revoked_at = ?
        WHERE token_hash = ? AND company_id = ? AND revoked_at IS NULL`;
  const result = companyId === null
    ? await db.prepare(query).bind(new Date(nowMs).toISOString(), tokenHash).run()
    : await db.prepare(query).bind(new Date(nowMs).toISOString(), tokenHash, companyId).run();
  const changes = Number(result?.meta?.changes ?? result?.changes ?? 0);
  return changes > 0;
}
