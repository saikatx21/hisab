/**
 * Phase 5 userauth pure-helper tests: validation, PBKDF2 hashing round-trip,
 * session token generation/hashing, and role -> permission mapping.
 *
 * No DB, no server. Uses the Web Crypto API available under Node's global
 * `crypto` (Node 20+).
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  AuthError, validateUsername, validatePassword, validateRole,
  hashPassword, verifyPassword, generateSessionToken, hashSessionToken,
  permissionsForRole, ROLES,
} from '../src/userauth.js';

test('validateUsername accepts valid names and normalizes whitespace', () => {
  assert.equal(validateUsername('  owner.1  '), 'owner.1');
  assert.equal(validateUsername('a_b-c'), 'a_b-c');
  assert.equal(validateUsername('Owner'), 'Owner');
  assert.equal(validateUsername('SAIKAT_Das-1'), 'SAIKAT_Das-1');
});

test('validateUsername rejects bad length and characters', () => {
  for (const bad of ['ab', 'x'.repeat(33), 'with space', 'ta\tb', 'emoji😀', 'a@b', 42, null]) {
    assert.throws(() => validateUsername(bad), AuthError, String(bad));
  }
});

test('validatePassword enforces length bounds only', () => {
  assert.equal(validatePassword('abcd1234'), 'abcd1234');
  assert.throws(() => validatePassword('short'), AuthError);
  assert.throws(() => validatePassword('x'.repeat(201)), AuthError);
  assert.throws(() => validatePassword(12345678), AuthError);
});

test('validateRole defaults to sales and rejects unknown roles', () => {
  assert.equal(validateRole(undefined), 'sales');
  assert.equal(validateRole(null), 'sales');
  assert.equal(validateRole('accountant'), 'accountant');
  assert.throws(() => validateRole('superuser'), AuthError);
  assert.throws(() => validateRole('OWNER'), AuthError);
});

test('hashPassword produces a verifiable, salted PBKDF2 string', async () => {
  const hash = await hashPassword('correct horse battery');
  assert.match(hash, /^pbkdf2\$sha256\$\d+\$[^$]+\$[^$]+$/);
  assert.equal(await verifyPassword('correct horse battery', hash), true);
  assert.equal(await verifyPassword('wrong password', hash), false);
});

test('hashPassword salts: two hashes of the same password differ', async () => {
  const a = await hashPassword('same-password-xyz');
  const b = await hashPassword('same-password-xyz');
  assert.notEqual(a, b);
  assert.equal(await verifyPassword('same-password-xyz', a), true);
  assert.equal(await verifyPassword('same-password-xyz', b), true);
});

test('verifyPassword rejects malformed/foreign hash strings without throwing', async () => {
  for (const bad of ['', 'plaintext', '$scrypt$1$2$3$x$y', 'pbkdf2$sha512$1$a$b', 'pbkdf2$sha256$0$a$b', null, 42]) {
    assert.equal(await verifyPassword('whatever', bad), false, String(bad));
  }
});

test('generateSessionToken is 64 hex chars and unique', () => {
  const a = generateSessionToken();
  const b = generateSessionToken();
  assert.match(a, /^[0-9a-f]{64}$/);
  assert.match(b, /^[0-9a-f]{64}$/);
  assert.notEqual(a, b);
});

test('hashSessionToken is deterministic SHA-256 hex', async () => {
  const token = generateSessionToken();
  const h1 = await hashSessionToken(token);
  const h2 = await hashSessionToken(token);
  assert.equal(h1, h2);
  assert.match(h1, /^[0-9a-f]{64}$/);
  assert.notEqual(h1, token);
});

test('permissionsForRole maps owner/admin to admin.all and limits others', () => {
  assert.deepEqual(permissionsForRole('owner'), ['admin.all']);
  assert.deepEqual(permissionsForRole('admin'), ['admin.all']);
  assert.deepEqual(permissionsForRole('sales'), [
    'inventory.read', 'sales.create', 'sales.print', 'customers.read', 'company.contact.read',
    'party.geofence.read', 'party.geofence.write',
  ]);
  assert.ok(!permissionsForRole('accountant').includes('admin.all'));
  assert.ok(!permissionsForRole('sales').includes('settings.write'));
  for (const role of ['accountant', 'sales', 'inventory', 'auditor']) {
    assert.ok(permissionsForRole(role).includes('company.contact.read'), role);
  }
  assert.deepEqual(permissionsForRole('nope'), []);
  for (const r of ROLES) assert.ok(Array.isArray(permissionsForRole(r)));
});

test('returned permission arrays are copies (mutation does not leak)', () => {
  const p = permissionsForRole('sales');
  p.push('admin.all');
  assert.ok(!permissionsForRole('sales').includes('admin.all'));
});
