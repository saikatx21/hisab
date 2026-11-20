/**
 * One-time passcode challenges: signup email verification AND login 2FA
 * share this module (both are "prove you received a 6-digit code at X").
 *
 * The raw code is never stored — only its SHA-256 hash, same principle as
 * auth_sessions storing only a token hash (userauth.js hashSessionToken).
 */

export class OtpError extends Error {
  constructor(message, status = 400) {
    super(message);
    this.status = status;
  }
}

const CODE_LENGTH = 6;
const EXPIRY_MINUTES = 10;
const MAX_ATTEMPTS = 5;
// Rate limit on REQUESTING a new code, independent of verify attempts: a
// burst of /signup/start calls for the same email/person must not let an
// attacker exhaust the recipient's inbox or probe for valid emails freely.
const MIN_SECONDS_BETWEEN_REQUESTS = 30;
const MAX_REQUESTS_PER_WINDOW = 5;
const REQUEST_WINDOW_MINUTES = 60;

async function sha256Hex(text) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map(b => b.toString(16).padStart(2, '0')).join('');
}

function generateCode() {
  // Reject into range rather than modulo, so every code 000000-999999 is
  // equally likely — a modulo bias here would make digit statistics
  // nonuniform, no different in spirit from the till-token comparison bug
  // class elsewhere in this codebase (never introduce an avoidable bias in
  // security-relevant randomness).
  const max = 10 ** CODE_LENGTH;
  const bound = Math.floor(0xffffffff / max) * max;
  let value;
  do {
    value = crypto.getRandomValues(new Uint32Array(1))[0];
  } while (value >= bound);
  return String(value % max).padStart(CODE_LENGTH, '0');
}

/**
 * Request a new OTP for signup (purpose='signup_email', keyed by email) or
 * login 2FA (purpose='login_2fa', keyed by personId). Returns the raw code
 * — the caller (the route) is responsible for emailing it and never
 * returning it in the HTTP response.
 */
export async function requestOtp(db, {
  purpose, email = null, personId = null, companyId = null, method = null,
  nowMs = Date.now(),
}) {
  if (purpose !== 'signup_email' && purpose !== 'login_2fa') {
    throw new OtpError('unknown OTP purpose', 500);
  }
  if (purpose === 'signup_email' && !email) throw new OtpError('email is required', 500);
  if (purpose === 'login_2fa' && !personId) throw new OtpError('personId is required', 500);

  const keyColumn = purpose === 'signup_email' ? 'email' : 'person_id';
  const keyValue = purpose === 'signup_email' ? email : personId;

  const windowStart = new Date(nowMs - REQUEST_WINDOW_MINUTES * 60_000).toISOString();
  const recent = await db.prepare(
    `SELECT created_at FROM otp_challenges
      WHERE purpose = ? AND ${keyColumn} = ? AND created_at >= ?
      ORDER BY created_at DESC`
  ).bind(purpose, keyValue, windowStart).all();
  const rows = recent.results ?? [];
  if (rows.length >= MAX_REQUESTS_PER_WINDOW) {
    throw new OtpError('too many codes requested; try again later', 429);
  }
  if (rows.length > 0) {
    const lastMs = Date.parse(rows[0].created_at);
    if (nowMs - lastMs < MIN_SECONDS_BETWEEN_REQUESTS * 1000) {
      throw new OtpError('please wait before requesting another code', 429);
    }
  }

  const code = generateCode();
  const otpHash = await sha256Hex(code);
  const expiresAt = new Date(nowMs + EXPIRY_MINUTES * 60_000).toISOString();
  const id = crypto.randomUUID();
  await db.prepare(
    `INSERT INTO otp_challenges
       (id, purpose, email, person_id, otp_hash, expires_at, company_id, method)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?)`
  ).bind(
    id, purpose, purpose === 'signup_email' ? email : null,
    purpose === 'login_2fa' ? personId : null, otpHash, expiresAt,
    purpose === 'login_2fa' ? companyId : null,
    purpose === 'login_2fa' ? method : null,
  ).run();

  return { challengeId: id, code };
}

/**
 * Verify a code against its challenge. Throws on wrong code, expiry,
 * already-consumed, or attempt exhaustion — never returns a boolean for
 * "wrong", so a caller can't accidentally treat a thrown network/DB error
 * the same as a deliberately-wrong code.
 */
export async function verifyOtp(db, { challengeId, code, nowMs = Date.now() }) {
  const row = await db.prepare(
    'SELECT * FROM otp_challenges WHERE id = ?'
  ).bind(challengeId).first();
  if (!row) throw new OtpError('unknown or expired challenge', 404);
  if (row.consumed_at) throw new OtpError('this code has already been used', 409);
  if (Date.parse(row.expires_at) <= nowMs) throw new OtpError('this code has expired', 410);
  if (row.attempts >= MAX_ATTEMPTS) throw new OtpError('too many incorrect attempts; request a new code', 429);

  const givenHash = await sha256Hex(String(code ?? '').trim());
  // Constant-time-ish comparison on the hash, same convention as
  // userauth.js's timingSafeEqual — the hash is hex text here, so compare
  // byte-by-byte rather than importing a byte-array helper for 6 bytes' worth
  // of difference.
  let diff = givenHash.length !== row.otp_hash.length ? 1 : 0;
  for (let i = 0; i < Math.min(givenHash.length, row.otp_hash.length); i++) {
    diff |= givenHash.charCodeAt(i) ^ row.otp_hash.charCodeAt(i);
  }
  if (diff !== 0) {
    await db.prepare('UPDATE otp_challenges SET attempts = attempts + 1 WHERE id = ?').bind(challengeId).run();
    throw new OtpError('incorrect code', 401);
  }

  await db.prepare(
    'UPDATE otp_challenges SET consumed_at = ? WHERE id = ?'
  ).bind(new Date(nowMs).toISOString(), challengeId).run();

  return {
    purpose: row.purpose, email: row.email, personId: row.person_id,
    companyId: row.company_id, method: row.method,
  };
}

/**
 * Create a login challenge without emailing a code. Used for TOTP, where the
 * second factor is the authenticator app: rate-limiting the *email* dispatch
 * here would also throttle a perfectly valid authenticator login. The stored
 * otp_hash is an unusable random marker, so this row can never accept an
 * emailed code.
 */
export async function createLoginChallenge(db, {
  personId, companyId, method, nowMs = Date.now(),
}) {
  if (method !== 'totp') throw new OtpError('unsupported login challenge method', 500);
  const id = crypto.randomUUID();
  const marker = await sha256Hex(crypto.randomUUID());
  const expiresAt = new Date(nowMs + EXPIRY_MINUTES * 60_000).toISOString();
  await db.prepare(
    `INSERT INTO otp_challenges
       (id, purpose, person_id, otp_hash, expires_at, company_id, method)
     VALUES (?, 'login_2fa', ?, ?, ?, ?, 'totp')`
  ).bind(id, personId, marker, expiresAt, companyId).run();
  return { challengeId: id };
}

const SIGNUP_TOKEN_VALID_MS = 30 * 60_000;

/**
 * Issue a short-lived signup token for an already-verified signup challenge.
 * The returned value is never stored — only its SHA-256 hash — and it is
 * deliberately different from the challenge id so verifying the code cannot
 * itself be replayed as proof of email ownership.
 */
export async function issueSignupToken(db, challengeId, nowMs = Date.now()) {
  const token = [...crypto.getRandomValues(new Uint8Array(32))]
    .map(byte => byte.toString(16).padStart(2, '0')).join('');
  const tokenHash = await sha256Hex(token);
  const expiresAt = new Date(nowMs + SIGNUP_TOKEN_VALID_MS).toISOString();
  await db.prepare(
    `UPDATE otp_challenges
        SET signup_token_hash = ?, signup_token_expires_at = ?
      WHERE id = ? AND purpose = 'signup_email' AND consumed_at IS NOT NULL`
  ).bind(tokenHash, expiresAt, challengeId).run();
  const row = await db.prepare(
    'SELECT id FROM otp_challenges WHERE id = ? AND signup_token_hash = ?'
  ).bind(challengeId, tokenHash).first();
  if (!row) throw new OtpError('email has not been verified', 401);
  return token;
}

/** Resolve a signup token to its verified signup challenge, or throw. */
export async function resolveSignupToken(db, token, nowMs = Date.now()) {
  if (typeof token !== 'string' || !/^[0-9a-f]{64}$/.test(token)) {
    throw new OtpError('signup_token is not valid', 401);
  }
  const tokenHash = await sha256Hex(token);
  const row = await db.prepare(
    `SELECT * FROM otp_challenges WHERE signup_token_hash = ?`
  ).bind(tokenHash).first();
  if (!row || row.purpose !== 'signup_email' || !row.consumed_at) {
    throw new OtpError('email has not been verified; start signup again', 401);
  }
  if (!row.signup_token_expires_at || Date.parse(row.signup_token_expires_at) <= nowMs) {
    throw new OtpError('verification has expired; start signup again', 401);
  }
  return row;
}
