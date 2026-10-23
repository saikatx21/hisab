import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  AuthError, ROLES, validateUsername, validatePassword, validateRole,
  hashPassword, verifyPassword, generateSessionToken, hashSessionToken,
  permissionsForRole,
} from '../src/userauth.js';

test('user and password validation is bounded', () => {
  assert.equal(validateUsername('  owner.1  '), 'owner.1');
  assert.equal(validatePassword('correct horse'), 'correct horse');
  assert.equal(validateRole(undefined), 'sales');
  for (const value of ['ab', 'bad name', 'x'.repeat(33), null]) {
    assert.throws(() => validateUsername(value), AuthError);
  }
  for (const value of ['short', 'x'.repeat(201), null]) {
    assert.throws(() => validatePassword(value), AuthError);
  }
  assert.throws(() => validateRole('superuser'), AuthError);
});

test('password hashes are salted and verifiable without storing plaintext', async () => {
  const first = await hashPassword('correct horse battery');
  const second = await hashPassword('correct horse battery');
  assert.match(first, /^pbkdf2\$sha256\$\d+\$[^$]+\$[^$]+$/);
  assert.notEqual(first, second);
  assert.equal(await verifyPassword('correct horse battery', first), true);
  assert.equal(await verifyPassword('wrong password', first), false);
  assert.equal(await verifyPassword('anything', 'plaintext'), false);
});

test('session tokens are random hex and only their hash is deterministic', async () => {
  const token = generateSessionToken();
  assert.match(token, /^[0-9a-f]{64}$/);
  assert.notEqual(token, generateSessionToken());
  const hash = await hashSessionToken(token);
  assert.match(hash, /^[0-9a-f]{64}$/);
  assert.equal(hash, await hashSessionToken(token));
  assert.notEqual(hash, token);
});

test('roles map to server-side permission copies', () => {
  assert.deepEqual(permissionsForRole('owner'), ['admin.all']);
  assert.deepEqual(permissionsForRole('sales'), ['inventory.read', 'sales.create', 'sales.print', 'customers.read']);
  assert.ok(!permissionsForRole('sales').includes('admin.all'));
  assert.deepEqual(permissionsForRole('unknown'), []);
  for (const role of ROLES) assert.ok(Array.isArray(permissionsForRole(role)));
});
