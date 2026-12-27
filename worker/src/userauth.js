/**
 * Phase 5 — real server-side user auth (login/session foundation).
 *
 * Deliberately SEPARATE from the deferred draft `auth.js`. That file holds the
 * never-wired JWT/scrypt/API-key/RBAC draft and the legacy-token middleware.
 * This file is the real, tested implementation that the active request path
 * uses for named users and revocable sessions.
 *
 * Nothing here posts to the ledger or touches money.
 *
 * Password storage:  PBKDF2-SHA-256, 210k iterations, 16-byte salt, 32-byte key.
 *   Format: pbkdf2$sha256$<iterations>$<saltB64>$<hashB64>
 * Session tokens:     32 random bytes, hex. Only SHA-256(token) is stored.
 */

export class AuthError extends Error {
  constructor(message, status = 400) {
    super(message);
    this.name = 'AuthError';
    this.status = status;
  }
}

// ---------------------------------------------------------------------------
// Role -> permission mapping (server-side RBAC; never trust the client).
// Permission names match the strings requireAuth()/hasPermission() already use.
// ---------------------------------------------------------------------------
export const ROLE_PERMISSIONS = {
  owner: ['admin.all'],
  admin: ['admin.all'],
  accountant: [
    'inventory.read', 'sales.read', 'sales.print', 'reports.view', 'reports.gstr',
    'settings.read', 'company.contact.read',
  ],
  sales: [
    'inventory.read', 'sales.create', 'sales.print', 'customers.read', 'company.contact.read',
    'party.geofence.read', 'party.geofence.write',
  ],
  inventory: ['inventory.read', 'inventory.write', 'company.contact.read'],
  auditor: ['reports.view', 'reports.gstr', 'sales.read', 'inventory.read', 'settings.read', 'company.contact.read'],
};

export const ROLES = Object.keys(ROLE_PERMISSIONS);

export function permissionsForRole(role) {
  return ROLE_PERMISSIONS[role] ? [...ROLE_PERMISSIONS[role]] : [];
}

// ---------------------------------------------------------------------------
// Validation (pure)
// ---------------------------------------------------------------------------

/** Usernames: 3-32 chars, letters (upper or lower), digits, dot, underscore, hyphen. Case-sensitive. */
export function validateUsername(username) {
  if (typeof username !== 'string') throw new AuthError('username must be a string');
  const u = username.trim();
  if (u.length < 3 || u.length > 32) throw new AuthError('username must be 3-32 characters');
  if (!/^[A-Za-z0-9._-]+$/.test(u)) {
    throw new AuthError('username may use only letters, digits, dot, underscore, hyphen');
  }
  return u;
}

/** Passwords: 8-200 chars. No composition rule beyond length; length wins. */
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

/** Company codes are human-entered tenant selectors, not arbitrary IDs. */
export function validateCompanyCode(code) {
  if (typeof code !== 'string') throw new AuthError('company_code must be a string');
  const value = code.trim().toLowerCase();
  if (value.length < 3 || value.length > 32 || !/^[a-z0-9][a-z0-9-]*$/.test(value)) {
    throw new AuthError('company_code must be 3-32 lowercase letters, digits or hyphens');
  }
  return value;
}

export function validateCompanyName(name) {
  if (typeof name !== 'string' || !name.trim() || name.trim().length > 120) {
    throw new AuthError('legal_name is required and must be at most 120 characters');
  }
  return name.trim();
}

// ---------------------------------------------------------------------------
// Password hashing (PBKDF2-SHA-256 via Web Crypto)
// ---------------------------------------------------------------------------

// Cloudflare Workers' Web Crypto caps PBKDF2 at 100000 iterations (requesting
// more throws NotSupportedError at runtime — it works in Node/local but fails on
// the deployed Worker). 100000 is also OWASP's documented PBKDF2-SHA256 floor.
// verifyPassword reads the iteration count from each stored hash, so hashes
// written at a different count still verify.
const PBKDF2_ITERATIONS = 100000;
const PBKDF2_SALT_LEN = 16;
const PBKDF2_KEY_LEN = 32;

const b64 = bytes => btoa(String.fromCharCode(...bytes));
const unb64 = str => Uint8Array.from(atob(str), c => c.charCodeAt(0));

async function pbkdf2(password, salt, iterations) {
  const key = await crypto.subtle.importKey(
    'raw', new TextEncoder().encode(password), { name: 'PBKDF2' }, false, ['deriveBits'],
  );
  const bits = await crypto.subtle.deriveBits(
    { name: 'PBKDF2', salt, iterations, hash: 'SHA-256' }, key, PBKDF2_KEY_LEN * 8,
  );
  return new Uint8Array(bits);
}

export async function hashPassword(password) {
  validatePassword(password);
  const salt = crypto.getRandomValues(new Uint8Array(PBKDF2_SALT_LEN));
  const hash = await pbkdf2(password, salt, PBKDF2_ITERATIONS);
  return `pbkdf2$sha256$${PBKDF2_ITERATIONS}$${b64(salt)}$${b64(hash)}`;
}

/** Constant-time comparison of two equal-length byte arrays. */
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
  let salt, expected;
  try {
    salt = unb64(parts[3]);
    expected = unb64(parts[4]);
  } catch {
    return false;
  }
  const actual = await pbkdf2(password, salt, iterations);
  return timingSafeEqual(actual, expected);
}

// ---------------------------------------------------------------------------
// Session tokens
// ---------------------------------------------------------------------------

export function generateSessionToken() {
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  return [...bytes].map(b => b.toString(16).padStart(2, '0')).join('');
}

export async function hashSessionToken(token) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(token));
  return [...new Uint8Array(digest)].map(b => b.toString(16).padStart(2, '0')).join('');
}

// ---------------------------------------------------------------------------
// DB operations
// ---------------------------------------------------------------------------

const MAX_FAILED_ATTEMPTS = 5;
const LOCK_MINUTES = 15;
const SESSION_TTL_HOURS = 24 * 30;
const REFRESH_TOKEN_TTL_DAYS = 90;
const REFRESH_TOKEN_GRACE_SECONDS = 60;

/**
 * Create a user. The FIRST user of a company is forced to 'owner' regardless of
 * the requested role, so a fresh deployment can be bootstrapped. Every later
 * user is created by an already-authenticated owner/admin (enforced by the
 * route, not here).
 *
 * Returns the new user's public shape (never the hash).
 */
export async function createUser(db, { companyId = 'default', username, password, role, displayName = '', actorId = null }) {
  const u = validateUsername(username);
  validatePassword(password);

  const existingCount = await db
    .prepare('SELECT COUNT(*) AS n FROM auth_users WHERE company_id = ?')
    .bind(companyId).first();
  const isFirst = (existingCount?.n ?? 0) === 0;
  const finalRole = isFirst ? 'owner' : validateRole(role);

  const dup = await db
    .prepare('SELECT id FROM auth_users WHERE company_id = ? AND username = ?')
    .bind(companyId, u).first();
  if (dup) throw new AuthError('username already exists', 409);

  const passwordHash = await hashPassword(password);
  const result = await db.prepare(
    `INSERT INTO auth_users (company_id, username, password_hash, role, display_name, actor_id)
     VALUES (?, ?, ?, ?, ?, ?)`,
  ).bind(companyId, u, passwordHash, finalRole, String(displayName ?? ''), actorId).run();

  const id = Number(result?.lastInsertRowid ?? result?.meta?.last_row_id ?? 0);
  return { id, companyId, username: u, role: finalRole, displayName: String(displayName ?? ''), isFirst };
}

/** Create a company and its first owner atomically. */
export async function createCompanyAndOwner(db, {
  companyCode,
  legalName,
  username,
  password,
  displayName = '',
}) {
  const code = validateCompanyCode(companyCode);
  const name = validateCompanyName(legalName);
  const u = validateUsername(username);
  validatePassword(password);
  const companyId = crypto.randomUUID();
  const passwordHash = await hashPassword(password);
  await db.batch([
    db.prepare(
      'INSERT INTO companies (id, code, legal_name) VALUES (?, ?, ?)',
    ).bind(companyId, code, name),
    db.prepare(
      `INSERT INTO auth_users
         (company_id, username, password_hash, role, display_name)
        VALUES (?, ?, ?, 'owner', ?)`,
    ).bind(companyId, u, passwordHash, String(displayName ?? '')),
    // A new tenant starts with its own identity only. Copying the legacy
    // `default` company's settings used to hand a new owner that company's
    // GSTIN, UPI VPA, invoice series and other business configuration —
    // cross-tenant data leakage disguised as a convenience default.
    db.prepare(
      `INSERT INTO settings (company_id, key, value) VALUES (?, 'legal_name', ?)`,
    ).bind(companyId, name),
  ]);
  const owner = await db.prepare(
    'SELECT id FROM auth_users WHERE company_id = ? AND username = ?',
  ).bind(companyId, u).first();
  return { id: companyId, code, legalName: name, username: u, userId: owner?.id ?? null };
}

export async function findCompanyByCode(db, companyCode) {
  const code = validateCompanyCode(companyCode);
  return db.prepare(
    'SELECT id, code, legal_name, is_active FROM companies WHERE code = ?',
  ).bind(code).first();
}

/**
 * Verify a username/password and, on success, return the user row public shape.
 * Enforces active flag and lockout. Increments failed_attempts on a bad
 * password and locks after MAX_FAILED_ATTEMPTS.
 *
 * Throws AuthError(401) on any failure (same message for unknown user and wrong
 * password, to avoid username enumeration).
 */
export async function authenticateLogin(db, { companyId = 'default', username, password, nowMs = Date.now() }) {
  const unauthorized = () => new AuthError('invalid username or password', 401);
  if (typeof username !== 'string' || typeof password !== 'string') throw unauthorized();

  let user = await db
    .prepare('SELECT * FROM auth_users WHERE company_id = ? AND username = ?')
    .bind(companyId, username.trim()).first();
  // Older production deployments stored the historical default account under
  // an entity UUID, while the company-session contract uses `default` for the
  // same legacy catalogue. Only bridge an unambiguous username here; newly
  // created companies never fall back across tenants.
  if (!user && companyId === 'default') {
    const legacy = await db.prepare(
      'SELECT * FROM auth_users WHERE company_id <> ? AND username = ?',
    ).bind(companyId, username.trim()).all();
    const matches = legacy.results ?? [];
    if (matches.length === 1) user = matches[0];
  }
  if (!user) throw unauthorized();
  if (user.is_active !== 1) throw new AuthError('account is disabled', 403);

  if (user.locked_until && Date.parse(user.locked_until) > nowMs) {
    throw new AuthError('account is temporarily locked', 403);
  }

  const ok = await verifyPassword(password, user.password_hash);
  if (!ok) {
    const attempts = (user.failed_attempts ?? 0) + 1;
    const lockUntil = attempts >= MAX_FAILED_ATTEMPTS
      ? new Date(nowMs + LOCK_MINUTES * 60 * 1000).toISOString()
      : null;
    await db.prepare(
      'UPDATE auth_users SET failed_attempts = ?, locked_until = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?',
    ).bind(attempts, lockUntil, user.id).run();
    throw unauthorized();
  }

  if ((user.failed_attempts ?? 0) !== 0 || user.locked_until) {
    await db.prepare(
      'UPDATE auth_users SET failed_attempts = 0, locked_until = NULL, updated_at = CURRENT_TIMESTAMP WHERE id = ?',
    ).bind(user.id).run();
  }

  return {
    id: user.id, companyId: user.company_id, username: user.username,
    role: user.role, displayName: user.display_name ?? '',
  };
}

/** Issue a session; raw access and refresh tokens are returned only once. */
export async function createSession(db, { userId, companyId = 'default', ipAddress = null, userAgent = null, nowMs = Date.now(), ttlHours = SESSION_TTL_HOURS }) {
  const token = generateSessionToken();
  const tokenHash = await hashSessionToken(token);
  const refreshToken = generateSessionToken();
  const refreshTokenHash = await hashSessionToken(refreshToken);
  const expiresAt = new Date(nowMs + ttlHours * 3600 * 1000).toISOString();
  const refreshExpiresAt = new Date(nowMs + REFRESH_TOKEN_TTL_DAYS * 24 * 3600 * 1000).toISOString();
  await db.prepare(
    `INSERT INTO auth_sessions
       (token_hash, user_id, company_id, expires_at, ip_address, user_agent,
        refresh_token_hash, refresh_expires_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
  ).bind(tokenHash, userId, companyId, expiresAt, ipAddress, userAgent, refreshTokenHash, refreshExpiresAt).run();
  return { token, expiresAt, refreshToken, refreshExpiresAt };
}

/**
 * Resolve a raw bearer token to an auth context, or null if invalid/expired/
 * revoked/disabled. Joins the user so role -> permissions is always current.
 */
export async function resolveSession(db, token, nowMs = Date.now()) {
  if (typeof token !== 'string' || !/^[0-9a-f]{64}$/.test(token)) return null;
  const tokenHash = await hashSessionToken(token);
  const row = await db.prepare(
    `SELECT s.token_hash, s.user_id, s.company_id, s.expires_at, s.revoked_at,
            u.username, u.role, u.is_active
       FROM auth_sessions s JOIN auth_users u ON s.user_id = u.id
      WHERE s.token_hash = ?`,
  ).bind(tokenHash).first();
  if (!row) return null;
  if (row.revoked_at) return null;
  if (row.is_active !== 1) return null;
  if (!row.expires_at || Date.parse(row.expires_at) <= nowMs) return null;

  return {
    userId: row.user_id,
    username: row.username,
    companyId: row.company_id,
    role: row.role,
    permissions: permissionsForRole(row.role),
    authType: 'session',
  };
}

/** Extend a still-valid access session and provision/rotate its refresh token. */
export async function renewSession(db, token, nowMs = Date.now()) {
  if (typeof token !== 'string' || !/^[0-9a-f]{64}$/.test(token)) return null;
  const tokenHash = await hashSessionToken(token);
  const refreshToken = generateSessionToken();
  const refreshTokenHash = await hashSessionToken(refreshToken);
  const expiresAt = new Date(nowMs + SESSION_TTL_HOURS * 3600 * 1000).toISOString();
  const refreshExpiresAt = new Date(nowMs + REFRESH_TOKEN_TTL_DAYS * 24 * 3600 * 1000).toISOString();
  const now = new Date(nowMs).toISOString();
  const previousRefreshValidUntil = new Date(nowMs + REFRESH_TOKEN_GRACE_SECONDS * 1000).toISOString();
  const result = await db.prepare(
    `UPDATE auth_sessions
        SET expires_at = ?,
            previous_refresh_token_hash = refresh_token_hash,
            previous_refresh_valid_until = ?,
            refresh_token_hash = ?,
            refresh_expires_at = ?
      WHERE token_hash = ?
        AND revoked_at IS NULL
        AND expires_at > ?
        AND EXISTS (
          SELECT 1 FROM auth_users u
           WHERE u.id = auth_sessions.user_id AND u.is_active = 1
        )`,
  ).bind(expiresAt, previousRefreshValidUntil, refreshTokenHash, refreshExpiresAt, tokenHash, now).run();
  const changes = Number(result?.meta?.changes ?? result?.changes ?? 0);
  return changes === 1 ? { expiresAt, refreshToken, refreshExpiresAt } : null;
}

/** Rotate an access/refresh pair, including after the access token has expired. */
export async function rotateSessionRefreshToken(db, refreshToken, nowMs = Date.now()) {
  if (typeof refreshToken !== 'string' || !/^[0-9a-f]{64}$/.test(refreshToken)) return null;
  const presentedHash = await hashSessionToken(refreshToken);
  const token = generateSessionToken();
  const tokenHash = await hashSessionToken(token);
  const nextRefreshToken = generateSessionToken();
  const nextRefreshTokenHash = await hashSessionToken(nextRefreshToken);
  const expiresAt = new Date(nowMs + SESSION_TTL_HOURS * 3600 * 1000).toISOString();
  const refreshExpiresAt = new Date(nowMs + REFRESH_TOKEN_TTL_DAYS * 24 * 3600 * 1000).toISOString();
  const now = new Date(nowMs).toISOString();
  const previousRefreshValidUntil = new Date(nowMs + REFRESH_TOKEN_GRACE_SECONDS * 1000).toISOString();
  const result = await db.prepare(
    `UPDATE auth_sessions
        SET token_hash = ?,
            expires_at = ?,
            previous_refresh_token_hash = refresh_token_hash,
            previous_refresh_valid_until = ?,
            refresh_token_hash = ?,
            refresh_expires_at = ?
      WHERE (refresh_token_hash = ?
             OR (previous_refresh_token_hash = ? AND previous_refresh_valid_until > ?))
        AND refresh_expires_at > ?
        AND revoked_at IS NULL
        AND EXISTS (
          SELECT 1 FROM auth_users u
           WHERE u.id = auth_sessions.user_id AND u.is_active = 1
        )`,
  ).bind(
    tokenHash, expiresAt, previousRefreshValidUntil, nextRefreshTokenHash, refreshExpiresAt,
    presentedHash, presentedHash, now, now,
  ).run();
  const changes = Number(result?.meta?.changes ?? result?.changes ?? 0);
  if (changes !== 1) return null;

  const user = await db.prepare(
    `SELECT s.company_id, u.id, u.username, u.role, u.display_name
       FROM auth_sessions s JOIN auth_users u ON u.id = s.user_id
      WHERE s.token_hash = ? AND s.refresh_token_hash = ? AND s.revoked_at IS NULL AND u.is_active = 1`,
  ).bind(tokenHash, nextRefreshTokenHash).first();
  if (!user) return null;
  return {
    token,
    expiresAt,
    refreshToken: nextRefreshToken,
    refreshExpiresAt,
    user: {
      id: user.id,
      username: user.username,
      role: user.role,
      displayName: user.display_name ?? '',
      companyId: user.company_id,
    },
  };
}

/** Revoke a session by its raw token. Idempotent. */
export async function revokeSession(db, token, nowMs = Date.now()) {
  if (typeof token !== 'string' || !/^[0-9a-f]{64}$/.test(token)) return false;
  const tokenHash = await hashSessionToken(token);
  const result = await db.prepare(
    'UPDATE auth_sessions SET revoked_at = ? WHERE token_hash = ? AND revoked_at IS NULL',
  ).bind(new Date(nowMs).toISOString(), tokenHash).run();
  const changes = Number(result?.meta?.changes ?? result?.changes ?? 0);
  return changes > 0;
}

// ---------------------------------------------------------------------------
// F44: multi-firm membership.
//
// One auth_users row is still scoped to exactly one company_id — linking does
// not merge or widen that. A link just records "the same person proved both
// passwords," so switchCompany() can later issue a session for the other side
// without asking for its password again. See 0038_user_company_links.sql for
// why username-text matching is not acceptable proof.
// ---------------------------------------------------------------------------

/**
 * Prove and record that the caller (authenticated as fromUserId) also owns
 * the account identified by companyCode/username/password in another
 * company. Throws the same unauthorized() shape as authenticateLogin on a
 * bad credential, so this never confirms or denies that a company/username
 * combination exists to an unproven caller.
 */
export async function linkCompany(db, { fromUserId, companyCode, username, password, nowMs = Date.now() }) {
  const company = await findCompanyByCode(db, companyCode);
  if (!company || company.is_active !== 1) {
    throw new AuthError('invalid company code or username/password', 401);
  }
  // authenticateLogin() already enforces active/lockout and bumps
  // failed_attempts on a wrong password — reuse it rather than re-check here.
  const linked = await authenticateLogin(db, { companyId: company.id, username, password, nowMs });
  if (linked.id === fromUserId) {
    throw new AuthError('cannot link an account to itself', 400);
  }

  // Store the pair in one canonical order so the same two accounts can only
  // ever produce one row, regardless of which side initiates the link.
  const [a, b] = fromUserId < linked.id ? [fromUserId, linked.id] : [linked.id, fromUserId];
  await db.prepare(
    `INSERT INTO user_company_links (owner_user_id, linked_user_id) VALUES (?, ?)
     ON CONFLICT(owner_user_id, linked_user_id) DO NOTHING`,
  ).bind(a, b).run();

  return { companyId: company.id, companyCode: company.code, companyName: company.legal_name, username: linked.username };
}

/**
 * List every company the given user can switch to without re-entering a
 * password: itself, plus every account linked to it in either direction.
 */
export async function listLinkedCompanies(db, userId) {
  const { results } = await db.prepare(
    `SELECT u.id AS user_id, u.company_id, u.username, u.role, c.code AS company_code, c.legal_name
       FROM auth_users u
       JOIN companies c ON c.id = u.company_id
      WHERE u.id = ?
         OR u.id IN (SELECT linked_user_id FROM user_company_links WHERE owner_user_id = ?)
         OR u.id IN (SELECT owner_user_id FROM user_company_links WHERE linked_user_id = ?)
      ORDER BY u.company_id`,
  ).bind(userId, userId, userId).all();
  return results.map(r => ({
    userId: r.user_id, companyId: r.company_id, companyCode: r.company_code,
    companyName: r.legal_name, username: r.username, role: r.role,
  }));
}

/**
 * Switch the caller's session to a linked company's account. Requires the
 * caller's current session's user to appear in listLinkedCompanies(target) —
 * never trust a client-supplied userId/companyId pair without that check, or
 * any session holder could switch into an unrelated company.
 */
export async function switchCompany(db, { currentUserId, targetCompanyId, ipAddress = null, userAgent = null, nowMs = Date.now() }) {
  const linked = await listLinkedCompanies(db, currentUserId);
  const target = linked.find(l => l.companyId === targetCompanyId);
  if (!target) throw new AuthError('that company is not linked to your account', 403);
  return createSession(db, {
    userId: target.userId, companyId: target.companyId, ipAddress, userAgent, nowMs,
  });
}
