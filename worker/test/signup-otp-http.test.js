/**
 * Person-level email+OTP signup: /auth/signup/start, /verify, /complete
 * (migration 0048).
 *
 * Proves: start sends an OTP (captured via a test double for sendEmail, not
 * a real network call) and refuses a duplicate email; verify rejects a wrong
 * code without consuming the real one, consumes on success, and refuses
 * reuse; complete requires a verified-and-not-stale signup_token, rejects a
 * bad username/password, and creates a people row with no plaintext
 * password; the full happy path start->verify->complete works end to end.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';
import { generateTotp } from '../src/totp.js';

const migrations = [
  '0001_initial.sql',
  '0002_foundation.sql',
  '0003_items_images.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0010_projects_timesheets.sql',
  '0011_service_posting_foundation.sql',
  '0012_service_billing_gating.sql',
  '0013_service_invoices.sql',
  '0014_service_receipts.sql',
  '0015_tds_receipts_26as.sql',
  '0016_service_wip.sql',
  '0017_service_over_time.sql',
  '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql',
  '0024_companies.sql',
  '0025_core_catalog_company_scope.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0036_company_settings_compat.sql',
  '0037_remove_global_username_unique.sql',
  '0038_user_company_links.sql',
  '0048_people_otp_webauthn.sql',
  '0053_company_purge_immutable_guard.sql',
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
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: 'test-token', POS_ADMIN_TOKEN: 'admin-token-x',
    EMAIL_FROM: 'test@example.invalid', OTP_HMAC_KEY: btoa('k'.repeat(32)),
    FIELD_ENCRYPTION_KEY: btoa('f'.repeat(32)) };
  const call = (path, { token, method = 'GET', body } = {}) => {
    const headers = new Headers();
    if (token) headers.set('Authorization', `Bearer ${token}`);
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

/** Fake the outbound Workers Email binding to keep delivery local. */
function captureOtp(f) {
  const sent = [];
  f.env.EMAIL = { async send(payload) {
    sent.push({ to: payload.to, subject: payload.subject, body: payload.text });
  } };
  const codeFor = email => {
    const entry = sent.findLast(s => s.to === email);
    const match = entry?.body.match(/code is (\d{6})/);
    return match?.[1] ?? null;
  };
  return { sent, codeFor };
}

const start = (f, email) => f.call('/auth/signup/start', { method: 'POST', body: { email } });
const verify = (f, challengeId, otp) => f.call('/auth/signup/verify', { method: 'POST', body: { challenge_id: challengeId, otp } });
const complete = (f, signupToken, username, password) =>
  f.call('/auth/signup/complete', { method: 'POST', body: { signup_token: signupToken,
    username, password, company_code: 'sample', legal_name: 'Sample Shop' } });

test('start sends an OTP and refuses a malformed email', async t => {
  const f = fixture(t);
  const otp = captureOtp(f);

  const bad = await start(f, 'not-an-email');
  assert.equal(bad.status, 400);

  const ok = await start(f, 'alice@example.com');
  const okBody = await ok.json();
  assert.equal(ok.status, 201, JSON.stringify(okBody));
  assert.equal(otp.sent.length, 1);
  assert.equal(otp.sent[0].to, 'alice@example.com');
  assert.match(otp.sent[0].body, /\d{6}/);
});

test('signup sends through the configured Brevo API key when no Email binding exists', async t => {
  const f = fixture(t);
  f.env.BREVO_API_KEY = 'test-brevo-key';
  f.env.FROM_EMAIL = 'no-reply@example.invalid';
  const originalFetch = globalThis.fetch;
  const requests = [];
  globalThis.fetch = async (url, init) => {
    requests.push({ url: String(url), init });
    return new Response('{"messageId":"test-message"}', { status: 201 });
  };
  t.after(() => { globalThis.fetch = originalFetch; });

  const res = await start(f, 'brevo@example.com');
  assert.equal(res.status, 201);
  assert.equal(requests.length, 1);
  assert.equal(requests[0].url, 'https://api.brevo.com/v3/smtp/email');
  assert.equal(requests[0].init.headers['api-key'], 'test-brevo-key');
  const payload = JSON.parse(requests[0].init.body);
  assert.equal(payload.sender.email, 'no-reply@example.invalid');
  assert.equal(payload.to[0].email, 'brevo@example.com');
  assert.match(payload.textContent, /\d{6}/);
});

test('start returns an indistinguishable challenge for an existing email', async t => {
  const f = fixture(t);
  f.sqlite.exec(
    "INSERT INTO people (id, email, username, password_hash) VALUES ('p1', 'taken@example.com', 'bob', 'h')"
  );
  captureOtp(f);
  const r = await start(f, 'taken@example.com');
  assert.equal(r.status, 201);
  assert.ok((await r.json()).challenge_id);
});

test('verify rejects a wrong code without consuming the real one, then accepts the real one', async t => {
  const f = fixture(t);
  const otp = captureOtp(f);
  const startBody = await (await start(f, 'alice@example.com')).json();
  const code = otp.codeFor('alice@example.com');
  assert.ok(code);

  const wrong = await verify(f, startBody.challenge_id, '000000' === code ? '111111' : '000000');
  assert.equal(wrong.status, 401);

  const right = await verify(f, startBody.challenge_id, code);
  const rightBody = await right.json();
  assert.equal(right.status, 200, JSON.stringify(rightBody));
  assert.equal(rightBody.verified, true);
  assert.equal(rightBody.email, 'alice@example.com');
});

test('verify refuses reuse of an already-consumed challenge', async t => {
  const f = fixture(t);
  const otp = captureOtp(f);
  const startBody = await (await start(f, 'alice@example.com')).json();
  const code = otp.codeFor('alice@example.com');

  const grant = (await (await verify(f, startBody.challenge_id, code)).json()).signup_token;
  const again = await verify(f, startBody.challenge_id, code);
  assert.equal(again.status, 409);
});

test('complete requires a verified signup_token and rejects a bad username/password', async t => {
  const f = fixture(t);
  const otp = captureOtp(f);
  const startBody = await (await start(f, 'alice@example.com')).json();

  const unverified = await complete(f, startBody.challenge_id, 'alice', 'hunter2hunter');
  assert.equal(unverified.status, 401);

  const code = otp.codeFor('alice@example.com');
  const grant = (await (await verify(f, startBody.challenge_id, code)).json()).signup_token;

  const badUsername = await complete(f, grant, 'a', 'hunter2hunter');
  assert.equal(badUsername.status, 400);

  const badPassword = await complete(f, grant, 'alice', 'short');
  assert.equal(badPassword.status, 400);
});

test('the full happy path creates a people row with no plaintext password stored', async t => {
  const f = fixture(t);
  const otp = captureOtp(f);
  const startBody = await (await start(f, 'alice@example.com')).json();
  const code = otp.codeFor('alice@example.com');
  const grant = (await (await verify(f, startBody.challenge_id, code)).json()).signup_token;

  const r = await complete(f, grant, 'alice', 'hunter2hunter');
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));
  assert.ok(body.token);
  assert.equal(body.user.company_code, 'sample');
  assert.equal(body.email, 'alice@example.com');
  assert.equal(body.username, 'alice');

  const row = f.sqlite.prepare('SELECT * FROM people WHERE id = ?').get(body.person_id);
  assert.ok(row.email_verified_at);
  assert.notEqual(row.password_hash, 'hunter2hunter');
  assert.ok(row.password_hash.length > 20);
});

test('an owner can recreate a purged company with the same verified email', async t => {
  const f = fixture(t);
  const mail = captureOtp(f);
  const email = 'restart@example.com';
  const firstChallenge = await (await start(f, email)).json();
  const firstGrant = (await (await verify(f, firstChallenge.challenge_id, mail.codeFor(email))).json()).signup_token;
  const first = await complete(f, firstGrant, 'restart-owner', 'password1');
  const firstBody = await first.json();
  assert.equal(first.status, 201, JSON.stringify(firstBody));

  const oldPersonId = firstBody.person_id;
  f.sqlite.prepare(
    "UPDATE people SET totp_secret_enc = 'old-secret', totp_enabled = 1, preferred_2fa = 'totp' WHERE id = ?",
  ).run(oldPersonId);
  f.sqlite.prepare(
    "INSERT INTO person_recovery_codes (id, person_id, code_hash) VALUES ('old-recovery', ?, 'hash')",
  ).run(oldPersonId);
  f.sqlite.prepare(
    "INSERT INTO webauthn_credentials (id, person_id, credential_id, public_key) VALUES ('old-key', ?, 'credential', 'public-key')",
  ).run(oldPersonId);

  const deleted = await f.call('/company', {
    method: 'DELETE', token: firstBody.token,
    body: { company_code: 'sample', current_password: 'password1' },
  });
  assert.equal(deleted.status, 200, await deleted.text());

  const nextChallenge = await (await start(f, email)).json();
  const nextGrant = (await (await verify(f, nextChallenge.challenge_id, mail.codeFor(email))).json()).signup_token;
  const recreated = await complete(f, nextGrant, 'restart-owner', 'newpassword1');
  const recreatedBody = await recreated.json();
  assert.equal(recreated.status, 201, JSON.stringify(recreatedBody));
  assert.equal(recreatedBody.user.company_code, 'sample');
  assert.notEqual(recreatedBody.person_id, oldPersonId);
  const freshPerson = f.sqlite.prepare('SELECT * FROM people WHERE id = ?').get(recreatedBody.person_id);
  assert.equal(freshPerson.totp_enabled, 0);
  assert.equal(freshPerson.totp_secret_enc, null);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM person_recovery_codes WHERE person_id = ?').get(oldPersonId).n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM webauthn_credentials WHERE person_id = ?').get(oldPersonId).n, 0);
});

test('a verified email still linked to a company is never removed during signup', async t => {
  const f = fixture(t);
  const mail = captureOtp(f);
  const email = 'active@example.com';
  const firstChallenge = await (await start(f, email)).json();
  const firstGrant = (await (await verify(f, firstChallenge.challenge_id, mail.codeFor(email))).json()).signup_token;
  const first = await complete(f, firstGrant, 'active-owner', 'password1');
  const firstBody = await first.json();
  assert.equal(first.status, 201, JSON.stringify(firstBody));
  f.sqlite.prepare(
    "INSERT INTO person_recovery_codes (id, person_id, code_hash) VALUES ('active-recovery', ?, 'hash')",
  ).run(firstBody.person_id);

  const secondChallenge = await (await start(f, email)).json();
  const secondGrant = (await (await verify(f, secondChallenge.challenge_id, mail.codeFor(email))).json()).signup_token;
  const duplicate = await complete(f, secondGrant, 'active-owner', 'newpassword1');
  assert.equal(duplicate.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM people WHERE id = ?').get(firstBody.person_id).n, 1);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM auth_users WHERE person_id = ?').get(firstBody.person_id).n, 1);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM person_recovery_codes WHERE id = ?').get('active-recovery').n, 1);
});

test('completing signup twice with the same signup_token is refused the second time', async t => {
  const f = fixture(t);
  const otp = captureOtp(f);
  const startBody = await (await start(f, 'alice@example.com')).json();
  const code = otp.codeFor('alice@example.com');
  const grant = (await (await verify(f, startBody.challenge_id, code)).json()).signup_token;

  const first = await complete(f, grant, 'alice', 'hunter2hunter');
  assert.equal(first.status, 201);

  // Same token reused for a second username: the backing email is already a
  // person now, so a second insert must fail on the email UNIQUE constraint.
  const second = await complete(f, grant, 'alice2', 'hunter2hunter');
  assert.equal(second.status, 401);
});

test('optional GSTIN, state and address are stored safely on signup', async t => {
  const f = fixture(t);
  const otp = captureOtp(f);
  const startBody = await (await start(f, 'profile@example.com')).json();
  const code = otp.codeFor('profile@example.com');
  const grant = (await (await verify(f, startBody.challenge_id, code)).json()).signup_token;

  const r = await f.call('/auth/signup/complete', { method: 'POST', body: {
    signup_token: grant, username: 'profileowner', password: 'password1',
    company_code: 'profile-shop', legal_name: 'Profile Shop',
    gstin: '29abcde1234f1z5', state_code: '29', address: '12 Market Road',
  } });
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));

  const settings = f.sqlite.prepare(
    'SELECT key, value FROM settings WHERE company_id = ?'
  ).all(body.user.company_id);
  const byKey = Object.fromEntries(settings.map(row => [row.key, row.value]));
  assert.equal(byKey.state_code, '29');
  assert.equal(byKey.address, '12 Market Road');
  assert.notEqual(byKey.gstin, '29ABCDE1234F1Z5');
  assert.match(byKey.gstin, /^v2:[0-9a-f]{16}:/);
});

test('an invalid optional GSTIN is rejected before any identity is created', async t => {
  const f = fixture(t);
  const otp = captureOtp(f);
  const startBody = await (await start(f, 'bad-gstin@example.com')).json();
  const code = otp.codeFor('bad-gstin@example.com');
  const grant = (await (await verify(f, startBody.challenge_id, code)).json()).signup_token;

  const r = await f.call('/auth/signup/complete', { method: 'POST', body: {
    signup_token: grant, username: 'badgstin', password: 'password1',
    company_code: 'bad-shop', legal_name: 'Bad Shop', gstin: 'not-a-gstin',
  } });
  assert.equal(r.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM people').get().n, 0);
  assert.equal(
    f.sqlite.prepare('SELECT COUNT(*) AS n FROM companies WHERE code = ?').get('bad-shop').n,
    0,
  );
});

test('login requires a second factor and creates one scoped session', async t => {
  const f = fixture(t);
  const mail = captureOtp(f);
  const email = 'auth@example.com';
  const { challenge_id } = await (await start(f, email)).json();
  const { signup_token } = await (await verify(f, challenge_id, mail.codeFor(email))).json();
  assert.notEqual(signup_token, challenge_id);
  assert.equal((await complete(f, challenge_id, 'alice', 'password1')).status, 401);
  const created = await complete(f, signup_token, 'alice', 'password1');
  assert.equal(created.status, 201);
  const { user, token } = await created.json();
  const post = (path, body, token) => f.call(path, {method: 'POST', body, token});
  const login = () => post('/auth/login', {company_code: 'sample', username: 'alice', password: 'password1'});
  const signIn = await login();
  assert.equal(signIn.status, 202);
  const challenge = await signIn.json();
  assert.equal(challenge.method, 'email_otp');
  assert.equal(challenge.token, undefined);
  const prove = () => post('/auth/login/verify', {challenge_id: challenge.challenge_id, otp: mail.codeFor(email)});
  const result = await prove();
  assert.equal(result.status, 200);
  assert.equal((await result.json()).user.company_id, user.company_id);
  assert.equal((await prove()).status, 409);
  const rejectedSetup = await post('/auth/totp/start', {password: 'wrong-password'}, token);
  assert.equal(rejectedSetup.status, 401);
  assert.equal((await rejectedSetup.json()).error, 'incorrect password');
  const enrollment = await (await post('/auth/totp/start', {password: 'password1'}, token)).json();
  assert.ok(enrollment.uri.startsWith('otpauth://'));
  const codes = await (await post('/auth/totp/confirm', {otp: await generateTotp(enrollment.secret)}, token)).json();
  assert.equal(codes.enabled, true);
  const again = await (await login()).json();
  assert.equal(again.method, 'totp');
  const recovered = await post('/auth/login/verify', {challenge_id: again.challenge_id, recovery_code: codes.recovery_codes[0]});
  assert.equal(recovered.status, 200);
});
