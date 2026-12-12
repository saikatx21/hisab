/**
 * Field-level encryption (worker/src/crypto.js) and its wiring into
 * parties.gstin, bank_accounts.account_number, settings.gstin, and
 * settings.merchant_upi_vpa
 * (migration 0048's FIELD_ENCRYPTION_KEY boundary — party name/phone/item
 * fields stay plaintext and searchable, per the user decision).
 *
 * Proves: encryptField/decryptField round-trip; a tampered ciphertext fails
 * closed (FieldCryptoError), never silently returns wrong plaintext; a
 * party's GSTIN is stored encrypted in the raw column but returned decrypted
 * over the API; same for a bank account's account_number and the merchant
 * UPI VPA in settings; party search by name still works unencrypted.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';
import {
  encryptField, decryptField, isEncryptedField, FieldCryptoError, DEV_FALLBACK_KEY_B64,
} from '../src/crypto.js';

const FIELD_ENCRYPTION_KEY = Buffer.from('0'.repeat(32)).toString('base64'); // 32 bytes, test-only
const OTHER_FIELD_ENCRYPTION_KEY = Buffer.from('1'.repeat(32)).toString('base64');
const THIRD_FIELD_ENCRYPTION_KEY = Buffer.from('2'.repeat(32)).toString('base64');
const PARTY_GSTIN_CONTEXT = {
  companyId: 'default', table: 'parties', field: 'gstin', recordId: 'P1',
};

async function legacyV1Ciphertext(plaintext, rootKey = FIELD_ENCRYPTION_KEY) {
  const key = await crypto.subtle.importKey(
    'raw', Buffer.from(rootKey, 'base64'), { name: 'AES-GCM' }, false, ['encrypt'],
  );
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const cipher = await crypto.subtle.encrypt(
    { name: 'AES-GCM', iv }, key, new TextEncoder().encode(plaintext),
  );
  return `v1:${Buffer.from(iv).toString('base64')}:${Buffer.from(cipher).toString('base64')}`;
}

const migrations = [
  '0001_initial.sql',
  '0002_foundation.sql',
  '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql',
  '0019_parties.sql',
  '0046_security.sql',
  '0055_party_network_invites.sql',
  '0020_party_transactions.sql',
  '0021_party_invoices.sql',
  '0022_stock_adjustments.sql',
  '0023_party_groups.sql',
  '0024_companies.sql',
  '0036_company_settings_compat.sql',
  '0040_locations.sql',
  '0041_bank_accounts.sql',
  '0049_import_template_fields.sql',
  '0052_item_party_attribution.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  t.after(() => sqlite.close());
  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { return sqlite.prepare(sql).get(...params) ?? null; },
      async run() { return sqlite.prepare(sql).run(...params); },
    };
  }
  const DB = {
    prepare: sql => statement(sql),
    async batch(statements) {
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const s of statements) results.push(await s.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) { sqlite.exec('ROLLBACK'); throw error; }
    },
  };
  const env = {
    DB, COMPANY_ID: 'default', POS_TOKEN: 'test-token', POS_ADMIN_TOKEN: 'admin-token-x',
    FIELD_ENCRYPTION_KEY, ENVIRONMENT: 'test',
  };
  const call = (path, { token = 'admin-token-x', method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

test('encryptField emits a versioned envelope and round-trips only in its bound context', async () => {
  const env = { FIELD_ENCRYPTION_KEY };
  const enc = await encryptField('29ABCDE1234F1Z5', env, PARTY_GSTIN_CONTEXT);
  assert.notEqual(enc, '29ABCDE1234F1Z5');
  assert.match(enc, /^v2:[0-9a-f]{16}:[A-Za-z0-9+/=]+:[A-Za-z0-9+/=]+$/);
  assert.equal(isEncryptedField(enc), true);
  assert.equal(isEncryptedField('29ABCDE1234F1Z5'), false);
  assert.equal(await decryptField(enc, env, PARTY_GSTIN_CONTEXT), '29ABCDE1234F1Z5');
  await assert.rejects(
    () => decryptField(enc, env, { ...PARTY_GSTIN_CONTEXT, companyId: 'other-company' }),
    FieldCryptoError,
  );
  await assert.rejects(
    () => decryptField(enc, env, { ...PARTY_GSTIN_CONTEXT, field: 'pan' }),
    FieldCryptoError,
  );
  assert.equal(await encryptField(null, env, PARTY_GSTIN_CONTEXT), null);
  assert.equal(await encryptField('', env, PARTY_GSTIN_CONTEXT), null);
  assert.equal(await decryptField(null, env, PARTY_GSTIN_CONTEXT), null);
});

test('tampering and a wrong key fail closed, never returning ciphertext as plaintext', async () => {
  const env = { FIELD_ENCRYPTION_KEY };
  const enc = await encryptField('secret-value', env, PARTY_GSTIN_CONTEXT);
  const [version, keyId, ivB64, cipherB64] = enc.split(':');
  const tamperedCipher = cipherB64.slice(0, -4) + (cipherB64.slice(-4) === 'AAAA' ? 'BBBB' : 'AAAA');
  await assert.rejects(
    () => decryptField(`${version}:${keyId}:${ivB64}:${tamperedCipher}`, env, PARTY_GSTIN_CONTEXT),
    FieldCryptoError,
  );
  await assert.rejects(
    () => decryptField(
      enc,
      { FIELD_ENCRYPTION_KEY: OTHER_FIELD_ENCRYPTION_KEY },
      PARTY_GSTIN_CONTEXT,
    ),
    FieldCryptoError,
  );
});

test('key rotation reads previous-key ciphertext but writes only with the active key', async () => {
  const oldEnv = { FIELD_ENCRYPTION_KEY };
  const oldCiphertext = await encryptField('old-secret', oldEnv, PARTY_GSTIN_CONTEXT);

  const rotatedEnv = {
    FIELD_ENCRYPTION_KEY: OTHER_FIELD_ENCRYPTION_KEY,
    FIELD_ENCRYPTION_PREVIOUS_KEYS: JSON.stringify([FIELD_ENCRYPTION_KEY]),
  };
  assert.equal(
    await decryptField(oldCiphertext, rotatedEnv, PARTY_GSTIN_CONTEXT),
    'old-secret',
  );

  const newCiphertext = await encryptField('new-secret', rotatedEnv, PARTY_GSTIN_CONTEXT);
  assert.notEqual(newCiphertext.split(':')[1], oldCiphertext.split(':')[1]);
  assert.equal(await decryptField(newCiphertext, rotatedEnv, PARTY_GSTIN_CONTEXT), 'new-secret');
  await assert.rejects(
    () => decryptField(newCiphertext, oldEnv, PARTY_GSTIN_CONTEXT),
    FieldCryptoError,
  );
  await assert.rejects(
    () => decryptField(oldCiphertext, {
      FIELD_ENCRYPTION_KEY: THIRD_FIELD_ENCRYPTION_KEY,
      FIELD_ENCRYPTION_PREVIOUS_KEYS: JSON.stringify([OTHER_FIELD_ENCRYPTION_KEY]),
    }, PARTY_GSTIN_CONTEXT),
    FieldCryptoError,
  );
});

test('legacy v1 ciphertext remains readable with an active or previous key', async () => {
  const legacy = await legacyV1Ciphertext('legacy-secret');
  assert.equal(
    await decryptField(legacy, { FIELD_ENCRYPTION_KEY }, PARTY_GSTIN_CONTEXT),
    'legacy-secret',
  );
  assert.equal(
    await decryptField(legacy, {
      FIELD_ENCRYPTION_KEY: OTHER_FIELD_ENCRYPTION_KEY,
      FIELD_ENCRYPTION_PREVIOUS_KEYS: JSON.stringify([FIELD_ENCRYPTION_KEY]),
    }, PARTY_GSTIN_CONTEXT),
    'legacy-secret',
  );
});

test("a party's GSTIN is stored encrypted but returned decrypted over the API", async t => {
  const f = fixture(t);
  const r = await f.call('/parties', {
    method: 'POST',
    body: { code: 'P1', name: 'Alice Traders', party_type: 'customer', gstin: '29ABCDE1234F1Z5' },
  });
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));
  assert.equal(body.party.gstin, '29ABCDE1234F1Z5');

  const rawRow = f.sqlite.prepare('SELECT gstin FROM parties WHERE code = ?').get('P1');
  assert.notEqual(rawRow.gstin, '29ABCDE1234F1Z5');
  assert.match(rawRow.gstin, /^v2:[0-9a-f]{16}:[A-Za-z0-9+/=]+:[A-Za-z0-9+/=]+$/);

  const get = await f.call(`/parties/${body.id}`);
  const getBody = await get.json();
  assert.equal(getBody.gstin, '29ABCDE1234F1Z5');

  const list = await f.call('/parties');
  const listBody = await list.json();
  assert.equal(listBody.find(p => p.code === 'P1').gstin, '29ABCDE1234F1Z5');
});

test('party search by name is unaffected (name/phone stay plaintext)', async t => {
  const f = fixture(t);
  await f.call('/parties', {
    method: 'POST',
    body: { code: 'P2', name: 'Bob Supplies', party_type: 'supplier', phone: '9876543210', gstin: '27XYZAB5678C1Z9' },
  });
  // The existing party list endpoint filters client-side in Android; server-side
  // this just confirms the plaintext name/phone round-trip unchanged.
  const list = await f.call('/parties');
  const row = (await list.json()).find(p => p.code === 'P2');
  assert.equal(row.name, 'Bob Supplies');
  assert.equal(row.phone, '9876543210');
});

test('a pre-encryption plaintext party remains readable without masking ciphertext failures', async t => {
  const f = fixture(t);
  f.sqlite.prepare(
    `INSERT INTO parties (company_id, code, name, party_type, gstin)
     VALUES (?, ?, ?, ?, ?)`,
  ).run('default', 'LEGACY', 'Legacy Traders', 'customer', '29ABCDE1234F1Z5');

  const list = await (await f.call('/parties')).json();
  assert.equal(list.find(row => row.code === 'LEGACY').gstin, '29ABCDE1234F1Z5');
});

test('updating a party\'s GSTIN re-encrypts the new value', async t => {
  const f = fixture(t);
  const created = await (await f.call('/parties', {
    method: 'POST', body: { code: 'P3', name: 'Carol Co', party_type: 'customer', gstin: '29ABCDE1234F1Z5' },
  })).json();

  await f.call(`/parties/${created.id}`, { method: 'PATCH', body: { gstin: '27NEWAB1234F1Z5' } });
  const get = await (await f.call(`/parties/${created.id}`)).json();
  assert.equal(get.gstin, '27NEWAB1234F1Z5');

  const rawRow = f.sqlite.prepare('SELECT gstin FROM parties WHERE id = ?').get(created.id);
  assert.notEqual(rawRow.gstin, '27NEWAB1234F1Z5');
});

test('changing a party code rebinds its unchanged GSTIN to the new context', async t => {
  const f = fixture(t);
  const created = await (await f.call('/parties', {
    method: 'POST', body: { code: 'P5', name: 'Echo Co', party_type: 'customer', gstin: '29ABCDE1234F1Z5' },
  })).json();
  const before = f.sqlite.prepare('SELECT gstin FROM parties WHERE id = ?').get(created.id).gstin;

  const patched = await f.call(`/parties/${created.id}`, {
    method: 'PATCH', body: { code: 'P5-NEW' },
  });
  assert.equal(patched.status, 200, JSON.stringify(await patched.json()));

  const get = await (await f.call(`/parties/${created.id}`)).json();
  assert.equal(get.code, 'P5-NEW');
  assert.equal(get.gstin, '29ABCDE1234F1Z5');
  const after = f.sqlite.prepare('SELECT gstin FROM parties WHERE id = ?').get(created.id).gstin;
  assert.notEqual(after, before);
});

test('an encrypted party value fails closed with the wrong key', async t => {
  const f = fixture(t);
  const created = await (await f.call('/parties', {
    method: 'POST', body: { code: 'P4', name: 'Delta Co', party_type: 'customer', gstin: '29ABCDE1234F1Z5' },
  })).json();

  f.env.FIELD_ENCRYPTION_KEY = OTHER_FIELD_ENCRYPTION_KEY;
  const response = await f.call(`/parties/${created.id}`);
  assert.equal(response.status, 500);
  assert.deepEqual(await response.json(), { error: 'internal error' });
});

test("a bank account's account_number is stored encrypted but returned decrypted", async t => {
  const f = fixture(t);
  const r = await f.call('/bank-accounts', {
    method: 'POST',
    body: { account_name: 'HDFC Current', account_number: '123456789012', ifsc: 'HDFC0001234' },
  });
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));

  const rawRow = f.sqlite.prepare('SELECT account_number FROM bank_accounts WHERE id = ?').get(body.id);
  assert.notEqual(rawRow.account_number, '123456789012');

  const get = await (await f.call(`/bank-accounts/${body.id}`)).json();
  assert.equal(get.account_number, '123456789012');

  const list = await (await f.call('/bank-accounts')).json();
  assert.equal(list[0].account_number, '123456789012');
});

test('merchant_upi_vpa is stored encrypted in settings but decrypted on read', async t => {
  const f = fixture(t);
  const put = await f.call('/settings', {
    method: 'PUT', body: { merchant_upi_vpa: 'shop@upi', merchant_upi_name: 'Shop Name' },
  });
  const putBody = await put.json();
  assert.equal(put.status, 200, JSON.stringify(putBody));
  assert.equal(putBody.merchant_upi_vpa, 'shop@upi');

  const rawRow = f.sqlite.prepare(
    "SELECT value FROM settings WHERE company_id = 'default' AND key = 'merchant_upi_vpa'"
  ).get();
  assert.notEqual(rawRow.value, 'shop@upi');

  const shop = await (await f.call('/shop')).json();
  assert.equal(shop.merchant_upi_vpa, 'shop@upi');

  const uri = await (await f.call('/upi/payment-uri?amount_paise=10000')).json();
  assert.match(uri.uri, /pa=shop%40upi/i);
});

test('company GSTIN is encrypted in settings and excluded from the till-scoped shop response', async t => {
  const f = fixture(t);
  const put = await f.call('/settings', {
    method: 'PUT', body: { gstin: '29ABCDE1234F1Z5' },
  });
  const putBody = await put.json();
  assert.equal(put.status, 200, JSON.stringify(putBody));
  assert.equal(putBody.gstin, '29ABCDE1234F1Z5');

  const raw = f.sqlite.prepare(
    "SELECT value FROM settings WHERE company_id = 'default' AND key = 'gstin'"
  ).get();
  assert.notEqual(raw.value, '29ABCDE1234F1Z5');
  assert.equal(isEncryptedField(raw.value), true);

  const settings = await (await f.call('/settings')).json();
  assert.equal(settings.gstin, '29ABCDE1234F1Z5');
  const shop = await (await f.call('/shop')).json();
  assert.equal(shop.gstin, undefined);
});

test('graceful dev/test fallback when FIELD_ENCRYPTION_KEY is missing or empty', async () => {
  for (const env of [{ ENVIRONMENT: 'development' }, { ENVIRONMENT: 'test' }, { ENVIRONMENT: 'development', FIELD_ENCRYPTION_KEY: '' }, { ENVIRONMENT: 'test', FIELD_ENCRYPTION_KEY: '   ' }]) {
    const enc = await encryptField('dev-test-gstin-123', env, PARTY_GSTIN_CONTEXT);
    assert.match(enc, /^v2:[0-9a-f]{16}:[A-Za-z0-9+/=]+:[A-Za-z0-9+/=]+$/);
    assert.equal(isEncryptedField(enc), true);
    assert.equal(await decryptField(enc, env, PARTY_GSTIN_CONTEXT), 'dev-test-gstin-123');
  }

  // Cross-decrypt between empty env and explicit fallback key
  const encEmpty = await encryptField('cross-check', { ENVIRONMENT: 'test' }, PARTY_GSTIN_CONTEXT);
  const decryptedWithFallbackKey = await decryptField(
    encEmpty,
    { FIELD_ENCRYPTION_KEY: DEV_FALLBACK_KEY_B64 },
    PARTY_GSTIN_CONTEXT,
  );
  assert.equal(decryptedWithFallbackKey, 'cross-check');
});

test('fails closed when FIELD_ENCRYPTION_KEY is missing in production', async () => {
  const prodEnv = { ENVIRONMENT: 'production' };
  await assert.rejects(
    () => encryptField('prod-secret', prodEnv, PARTY_GSTIN_CONTEXT),
    FieldCryptoError,
  );

  await assert.rejects(
    () => encryptField('prod-secret', {}, PARTY_GSTIN_CONTEXT),
    FieldCryptoError,
  );
  await assert.rejects(
    () => decryptField(
      'v2:1234567890abcdef:dGVzdGl2MTIzNDU2:dGVzdGNpcGhlcjEyMzQ1Ng==',
      prodEnv,
      PARTY_GSTIN_CONTEXT,
    ),
    FieldCryptoError,
  );

  const prodEnvEmptyKey = { ENVIRONMENT: 'production', FIELD_ENCRYPTION_KEY: '   ' };
  await assert.rejects(
    () => encryptField('prod-secret', prodEnvEmptyKey, PARTY_GSTIN_CONTEXT),
    FieldCryptoError,
  );
});

test('POST /parties, POST /bank-accounts, and PUT /settings succeed without FIELD_ENCRYPTION_KEY', async t => {
  const f = fixture(t);
  delete f.env.FIELD_ENCRYPTION_KEY;

  // 1. Create party with GSTIN
  const partyRes = await f.call('/parties', {
    method: 'POST',
    body: { code: 'P_NO_KEY', name: 'NoKey Traders', party_type: 'customer', gstin: '29ABCDE1234F1Z5' },
  });
  const partyBody = await partyRes.json();
  assert.equal(partyRes.status, 201, JSON.stringify(partyBody));
  assert.equal(partyBody.party.gstin, '29ABCDE1234F1Z5');

  // Verify stored encrypted in DB
  const rawParty = f.sqlite.prepare('SELECT gstin FROM parties WHERE code = ?').get('P_NO_KEY');
  assert.notEqual(rawParty.gstin, '29ABCDE1234F1Z5');
  assert.equal(isEncryptedField(rawParty.gstin), true);

  // Read back via GET
  const getParty = await (await f.call(`/parties/${partyBody.id}`)).json();
  assert.equal(getParty.gstin, '29ABCDE1234F1Z5');

  // 2. Create bank account
  const bankRes = await f.call('/bank-accounts', {
    method: 'POST',
    body: { account_name: 'Dev Bank', account_number: '987654321098', ifsc: 'SBIN0001234' },
  });
  const bankBody = await bankRes.json();
  assert.equal(bankRes.status, 201, JSON.stringify(bankBody));
  assert.equal(Object.hasOwn(bankBody, 'account_number'), false,
    'account creation must not echo the sensitive account number');

  const savedBank = await (await f.call(`/bank-accounts/${bankBody.id}`)).json();
  assert.equal(savedBank.account_number, '987654321098',
    'an authorized read returns the decrypted account number');

  // Verify stored encrypted in DB
  const rawBank = f.sqlite.prepare('SELECT account_number FROM bank_accounts WHERE id = ?').get(bankBody.id);
  assert.notEqual(rawBank.account_number, '987654321098');
  assert.equal(isEncryptedField(rawBank.account_number), true);

  // 3. Put settings with encrypted keys
  const putRes = await f.call('/settings', {
    method: 'PUT',
    body: { merchant_upi_vpa: 'devshop@upi', gstin: '27ABCDE1234F1Z9' },
  });
  const putBody = await putRes.json();
  assert.equal(putRes.status, 200, JSON.stringify(putBody));
  assert.equal(putBody.merchant_upi_vpa, 'devshop@upi');
  assert.equal(putBody.gstin, '27ABCDE1234F1Z9');
});
