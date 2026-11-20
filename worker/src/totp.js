/**
 * RFC 6238 TOTP (HMAC-SHA1, 30s step, 6 digits) — written fresh.
 *
 * NOT reusing worker/src/auth.js's existing draft: its verifyTotp() claims a
 * ±1 time-step window but the loop body never actually shifts the counter
 * before calling generateTotp() again, so the "window" check is a no-op —
 * a code from the previous or next 30s step is silently rejected. That bug
 * matters here: TOTP without step tolerance fails real logins whenever the
 * client and server clocks drift by even a few seconds, or the user is slow
 * typing the code as a step boundary passes.
 */

export class TotpError extends Error {}

const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'; // RFC 4648 base32
const STEP_SECONDS = 30;
const DIGITS = 6;

function base32Decode(str) {
  const clean = str.toUpperCase().replace(/[^A-Z2-7]/g, '');
  let bits = 0, value = 0;
  const out = [];
  for (const ch of clean) {
    const idx = ALPHABET.indexOf(ch);
    value = (value << 5) | idx;
    bits += 5;
    if (bits >= 8) {
      bits -= 8;
      out.push((value >> bits) & 0xff);
    }
  }
  return new Uint8Array(out);
}

function base32Encode(bytes) {
  let bits = 0, value = 0, out = '';
  for (const byte of bytes) {
    value = (value << 8) | byte;
    bits += 8;
    while (bits >= 5) {
      bits -= 5;
      out += ALPHABET[(value >> bits) & 31];
    }
  }
  if (bits > 0) out += ALPHABET[(value << (5 - bits)) & 31];
  return out;
}

/** A fresh random TOTP secret, base32-encoded (what authenticator apps expect). */
export function generateTotpSecret() {
  return base32Encode(crypto.getRandomValues(new Uint8Array(20)));
}

async function hmacCounter(secretB32, counter) {
  const key = base32Decode(secretB32);
  if (key.length === 0) throw new TotpError('TOTP secret is not valid base32');
  const counterBytes = new Uint8Array(8);
  let c = BigInt(counter);
  for (let i = 7; i >= 0; i--) {
    counterBytes[i] = Number(c & 0xffn);
    c >>= 8n;
  }
  const cryptoKey = await crypto.subtle.importKey('raw', key, { name: 'HMAC', hash: 'SHA-1' }, false, ['sign']);
  const mac = new Uint8Array(await crypto.subtle.sign('HMAC', cryptoKey, counterBytes));
  const offset = mac[19] & 0xf;
  const code = ((mac[offset] & 0x7f) << 24) | (mac[offset + 1] << 16) | (mac[offset + 2] << 8) | mac[offset + 3];
  return String(code % 10 ** DIGITS).padStart(DIGITS, '0');
}

/** The code for a given instant (defaults to now). */
export async function generateTotp(secretB32, atMs = Date.now()) {
  const counter = Math.floor(atMs / 1000 / STEP_SECONDS);
  return hmacCounter(secretB32, counter);
}

/**
 * Verify a code against the secret, tolerating ±window steps (default 1 —
 * 30s before/after) to absorb clock drift and typing delay. This is the
 * part the old draft got wrong: here the counter is actually recomputed for
 * each offset, not just generateTotp() called again unchanged.
 */
export async function verifyTotp(secretB32, code, { window = 1, atMs = Date.now() } = {}) {
  const given = String(code ?? '').trim();
  if (!/^\d{6}$/.test(given)) return false;
  const counter = Math.floor(atMs / 1000 / STEP_SECONDS);
  for (let offset = -window; offset <= window; offset++) {
    const expected = await hmacCounter(secretB32, counter + offset);
    let diff = expected.length !== given.length ? 1 : 0;
    for (let i = 0; i < Math.min(expected.length, given.length); i++) {
      diff |= expected.charCodeAt(i) ^ given.charCodeAt(i);
    }
    if (diff === 0) return true;
  }
  return false;
}

/**
 * The otpauth:// URI an authenticator app's QR scanner expects. issuer and
 * accountLabel are both URL-encoded; this never includes the secret in any
 * other form (e.g. logged) beyond this one URI.
 */
export function totpUri(secretB32, { issuer = 'Hisab', accountLabel }) {
  const label = encodeURIComponent(`${issuer}:${accountLabel}`);
  const params = new URLSearchParams({
    secret: secretB32,
    issuer,
    algorithm: 'SHA1',
    digits: String(DIGITS),
    period: String(STEP_SECONDS),
  });
  return `otpauth://totp/${label}?${params.toString()}`;
}
