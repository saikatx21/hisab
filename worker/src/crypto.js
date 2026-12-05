/**
 * Field-level encryption (AES-GCM via Web Crypto — the same crypto API
 * family userauth.js already uses for PBKDF2, no new runtime capability).
 *
 * Used for TOTP secret storage (people.totp_secret_enc) and encrypted,
 * sensitive-but-never-searched columns (parties.gstin,
 * bank_accounts.account_number, settings.gstin, settings.merchant_upi_vpa).
 * Party/item name
 * and phone are deliberately NOT encrypted here — they're read via LIKE in
 * search today, and encrypting them would need a separate searchable-hash
 * index, which is out of scope for this change (user decision).
 *
 * Active root key: env.FIELD_ENCRYPTION_KEY, 32 random bytes, base64-encoded,
 * set via `wrangler secret put FIELD_ENCRYPTION_KEY`. Generate with:
 *   node -e "console.log(require('crypto').randomBytes(32).toString('base64'))"
 *
 * Rotation: move the old active key into the JSON-array secret
 * FIELD_ENCRYPTION_PREVIOUS_KEYS, then replace FIELD_ENCRYPTION_KEY. New
 * writes use only the active key; reads select the key id carried by the v2
 * envelope. The previous-key list is deliberately bounded to avoid turning a
 * malformed secret into unbounded per-request crypto work.
 */

export class FieldCryptoError extends Error {
  constructor(message) {
    super(message);
    this.name = 'FieldCryptoError';
  }
}

const IV_LEN = 12; // AES-GCM standard nonce size
const ENVELOPE_VERSION = 'v2';
const LEGACY_ENVELOPE_VERSION = 'v1';
const KEY_ID_HEX_LEN = 16;
const MAX_PREVIOUS_KEYS = 8;

function encryptionContext(context) {
  if (!context || typeof context !== 'object') {
    throw new FieldCryptoError('field encryption context is required');
  }
  const normalized = {};
  for (const key of ['companyId', 'table', 'field', 'recordId']) {
    const value = context[key];
    if (typeof value !== 'string' || value.trim() === '') {
      throw new FieldCryptoError(`field encryption context ${key} is required`);
    }
    normalized[key] = value.trim();
  }
  return new TextEncoder().encode(JSON.stringify(normalized));
}

function bytesToBase64(bytes) {
  let binary = '';
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary);
}

function base64ToBytes(value) {
  const binary = atob(value);
  return Uint8Array.from(binary, char => char.charCodeAt(0));
}

/** True only for a recognized encrypted-field envelope, current or legacy. */
export function isEncryptedField(value) {
  return typeof value === 'string' && (
    value.startsWith(`${ENVELOPE_VERSION}:`) ||
    value.startsWith(`${LEGACY_ENVELOPE_VERSION}:`)
  );
}

export const DEV_FALLBACK_KEY_B64 = btoa('pos-hybrid-dev-field-encryption-key!');

function decodeRootKey(b64, label, env) {
  if (typeof b64 !== 'string' || !b64.trim()) {
    if (!['development', 'test'].includes(env?.ENVIRONMENT)) {
      throw new FieldCryptoError(`${label} is not configured`);
    }
    b64 = DEV_FALLBACK_KEY_B64;
  }
  let raw;
  try {
    raw = base64ToBytes(b64.trim());
  } catch {
    throw new FieldCryptoError(`${label} must be valid base64`);
  }
  if (raw.length === 36 && b64.trim() === DEV_FALLBACK_KEY_B64) {
    raw = raw.slice(0, 32);
  }
  if (raw.length !== 32) {
    throw new FieldCryptoError(`${label} must decode to exactly 32 bytes`);
  }
  return raw;
}

async function importRootKey(b64, label, env) {
  const raw = decodeRootKey(b64, label, env);
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', raw));
  const id = [...digest.slice(0, KEY_ID_HEX_LEN / 2)]
    .map(byte => byte.toString(16).padStart(2, '0')).join('');
  const key = await crypto.subtle.importKey(
    'raw', raw, { name: 'AES-GCM' }, false, ['encrypt', 'decrypt'],
  );
  return { id, key };
}

function previousKeyStrings(env) {
  const configured = env?.FIELD_ENCRYPTION_PREVIOUS_KEYS;
  if (configured == null || configured === '') return [];
  let parsed;
  try {
    parsed = JSON.parse(configured);
  } catch {
    throw new FieldCryptoError('FIELD_ENCRYPTION_PREVIOUS_KEYS must be a JSON array');
  }
  if (!Array.isArray(parsed) || parsed.length > MAX_PREVIOUS_KEYS ||
      parsed.some(value => typeof value !== 'string' || !value.trim())) {
    throw new FieldCryptoError(
      `FIELD_ENCRYPTION_PREVIOUS_KEYS must contain at most ${MAX_PREVIOUS_KEYS} base64 keys`,
    );
  }
  return parsed;
}

async function keyring(env) {
  const active = await importRootKey(env?.FIELD_ENCRYPTION_KEY, 'FIELD_ENCRYPTION_KEY', env);
  const previous = await Promise.all(previousKeyStrings(env).map((value, index) =>
    importRootKey(value, `FIELD_ENCRYPTION_PREVIOUS_KEYS[${index}]`, env)));
  const byId = new Map();
  for (const candidate of [active, ...previous]) {
    if (!byId.has(candidate.id)) byId.set(candidate.id, candidate);
  }
  return { active, previous, byId };
}

/**
 * Encrypt one plaintext field. The versioned envelope carries a key id, IV,
 * and ciphertext. The IV is not secret, but must never repeat under one key.
 * Returns null for null/blank input, so an empty/absent field stays
 * empty/absent rather than becoming a stored "encrypted empty string".
 */
export async function encryptField(plaintext, env, context) {
  if (plaintext == null || plaintext === '') return null;
  const { active } = await keyring(env);
  const iv = crypto.getRandomValues(new Uint8Array(IV_LEN));
  const data = new TextEncoder().encode(String(plaintext));
  const additionalData = encryptionContext(context);
  const cipher = await crypto.subtle.encrypt(
    { name: 'AES-GCM', iv, additionalData },
    active.key,
    data,
  );
  return `${ENVELOPE_VERSION}:${active.id}:${bytesToBase64(iv)}:${bytesToBase64(new Uint8Array(cipher))}`;
}

async function decryptWithKey(key, iv, cipher, additionalData) {
  try {
    const algorithm = { name: 'AES-GCM', iv };
    if (additionalData !== undefined) algorithm.additionalData = additionalData;
    return await crypto.subtle.decrypt(
      algorithm, key, cipher,
    );
  } catch {
    return null;
  }
}

/**
 * Decrypt a value produced by encryptField. Returns null for null input.
 * Throws FieldCryptoError on a malformed value or failed authentication
 * (wrong key, tampered ciphertext) — the caller must not silently treat a
 * decryption failure as "no value", since that would hide data corruption
 * or a key mismatch as if the field were simply empty.
 */
export async function decryptField(stored, env, context) {
  if (stored == null) return null;
  const parts = String(stored).split(':');
  const version = parts[0];
  const isCurrent = version === ENVELOPE_VERSION && parts.length === 4;
  const isLegacy = version === LEGACY_ENVELOPE_VERSION && parts.length === 3;
  if (!isCurrent && !isLegacy) {
    throw new FieldCryptoError('stored value is not a supported encrypted field envelope');
  }
  const keyId = isCurrent ? parts[1] : null;
  if (isCurrent && !/^[0-9a-f]{16}$/.test(keyId)) {
    throw new FieldCryptoError('stored value has an invalid field-encryption key id');
  }
  const ivB64 = parts[isCurrent ? 2 : 1];
  const cipherB64 = parts[isCurrent ? 3 : 2];
  let iv, cipher;
  try {
    iv = base64ToBytes(ivB64);
    cipher = base64ToBytes(cipherB64);
  } catch {
    throw new FieldCryptoError('stored value is not valid base64');
  }
  if (iv.length !== IV_LEN || cipher.length < 16) {
    throw new FieldCryptoError('stored value has invalid encrypted field lengths');
  }
  const keys = await keyring(env);
  const additionalData = encryptionContext(context);
  if (isCurrent) {
    const selected = keys.byId.get(keyId);
    if (!selected) {
      throw new FieldCryptoError('decryption failed: encrypted field key is unavailable');
    }
    const plain = await decryptWithKey(selected.key, iv, cipher, additionalData);
    if (!plain) {
      throw new FieldCryptoError('decryption failed: wrong context or tampered ciphertext');
    }
    return new TextDecoder().decode(plain);
  }

  // v1 did not carry a key id. Try the active key first, then the bounded
  // previous-key list, solely for safe rotation of pre-v2 ciphertext.
  for (const candidate of [keys.active, ...keys.previous]) {
    // Legacy v1 envelopes predate contextual AAD. Keep them readable during
    // rotation; every new write is v2 and context-bound.
    const plain = await decryptWithKey(candidate.key, iv, cipher, undefined);
    if (plain) return new TextDecoder().decode(plain);
  }
  throw new FieldCryptoError('decryption failed: wrong key, context, or tampered ciphertext');
}
