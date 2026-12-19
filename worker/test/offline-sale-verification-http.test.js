import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { createHash, generateKeyPairSync, sign } from 'node:crypto';
import worker from '../src/index.js';

const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql', '0004_refunds.sql', '0005_actor_identity.sql',
  '0007_sale_payments.sql', '0008_supplier_returns.sql',
  '0026_core_financial_company_scope.sql', '0040_locations.sql',
  '0050_quantity_milliunits.sql', '0018_auth_users_sessions.sql', '0086_offline_sync_devices.sql', '0087_offline_sale_verification_checkpoints.sql', '0090_product_gst_rate_history.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

const source = JSON.stringify({
  source: 'android', registration: 'regular', seller_state_code: '19', place_of_supply: '27',
  round_off_enabled: true, invoice_discount_paise: 200, payment_mode: 'split',
  payments: [{ payment_mode: 'cash', amount_paise: 5000 }, { payment_mode: 'credit', amount_paise: 6400 }],
  items: [{ id: 'tea-1', kind: 'good', gst_rate_bps: 1800, price_mode: 'inclusive', qty: 1, price: 11800, discount_paise: 100 }],
});
const calculation = JSON.stringify({
  registration: 'regular', place_of_supply: '27', total_paise: 11400,
  goods_taxable_paise: 9700, service_taxable_paise: 0, cgst_paise: 0, sgst_paise: 0,
  igst_paise: 1746, round_off_paise: -46,
  lines: [{ product_id: 'tea-1', kind: 'good', quantity_milli: 1000, taxable_paise: 9700, cgst_paise: 0, sgst_paise: 0, igst_paise: 1746 }],
});
const fifoAllocations = [{ line_number: 0, allocation_number: 0, lot_id: 17, qty_milli: 1000, cost_paise: 2500 }];
const voucherLines = [
  { account_code: '1000', debit_paise: 5000, credit_paise: 0 },
  { account_code: '1100', debit_paise: 6400, credit_paise: 0 },
  { account_code: '4000', debit_paise: 0, credit_paise: 9700 },
  { account_code: '2120', debit_paise: 0, credit_paise: 1746 },
  { account_code: '5900', debit_paise: 46, credit_paise: 0 },
  { account_code: '5000', debit_paise: 2500, credit_paise: 0 },
  { account_code: '1200', debit_paise: 0, credit_paise: 2500 },
];
const entry = (clientRef = 'sale-1') => ({
  client_ref: clientRef, business_date: '2026-12-15', created_at_millis: Date.parse('2026-12-15T10:00:00+05:30'), source_json: source,
  calculation_json: calculation, fifo_allocations: fifoAllocations, voucher_lines: voucherLines,
});

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  const user = sqlite.prepare(`INSERT INTO auth_users (company_id, username, password_hash, role, display_name)
    VALUES ('company-a', 'verify-admin', 'unused', 'admin', 'Verify Admin')`).run();
  const userId = Number(user.lastInsertRowid);
  const sessionToken = 'a'.repeat(64);
  sqlite.prepare('INSERT INTO auth_sessions (token_hash, user_id, company_id, expires_at) VALUES (?, ?, ?, ?)')
    .run(createHash('sha256').update(sessionToken).digest('hex'), userId, 'company-a', '2999-01-01T00:00:00Z');
  const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  const publicKeySpki = publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
  const deviceId = createHash('sha256').update(Buffer.from(publicKeySpki, 'base64')).digest('hex');
  sqlite.prepare(`INSERT INTO offline_sync_devices
    (company_id, device_id, user_id, public_key_spki, display_name, role, status, is_primary_writer)
    VALUES ('company-a', ?, ?, ?, 'Verifier test device', 'admin', 'active', 1)`)
    .run(deviceId, userId, publicKeySpki);
  sqlite.prepare('INSERT INTO products (id, name, price, stock, category, company_id, kind, gst_rate_bps, unit) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)').run('tea-1', 'Tea', 11800, 0, 'tea', 'company-a', 'good', 1800, 'PCS');
  sqlite.prepare('INSERT INTO product_gst_rate_history (company_id, product_id, gst_rate_bps, effective_from) VALUES (?, ?, ?, ?)').run('company-a', 'tea-1', 1800, '2026-12-01');
  sqlite.prepare('INSERT INTO locations (id, company_id, name) VALUES (?, ?, ?)').run('loc_main_company-a', 'company-a', 'Main');
  sqlite.prepare('INSERT INTO stock_lots (id, product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise, purchase_line_id, received_at, company_id, qty_in_milli, qty_remaining_milli, location_id) VALUES (?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?)').run(17, 'tea-1', 1.5, 1.5, 3750, 3750, '2026-12-15T00:00:00Z', 'company-a', 1500, 1500, 'loc_main_company-a');
  t.after(() => sqlite.close());
  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { return sqlite.prepare(sql).get(...params) ?? null; },
      async run() { return sqlite.prepare(sql).run(...params); },
    };
  }
  const env = { COMPANY_ID: 'company-a', POS_ADMIN_TOKEN: 'admin-token-x', POS_TOKEN: 'test-token', DB: { prepare: sql => statement(sql) } };
  const call = (body, token = sessionToken, editRaw = raw => raw) => {
    let requestBody = body;
    if (body && typeof body === 'object' && Array.isArray(body.entries) && body.manifest === undefined) {
      const entries = body.entries.map((row, index) => ({ ...row, device_sequence: row.device_sequence ?? index + 1 }));
      const canonical = entries.map(row => `${row.device_sequence}\t${row.client_ref}\n`).join('');
      requestBody = {
        ...body,
        entries,
        manifest: {
          device_id: deviceId,
          business_date: body.business_date,
          cutoff_at: body.cutoff_at,
          count: entries.length,
          first_sequence: entries[0]?.device_sequence ?? null,
          last_sequence: entries.at(-1)?.device_sequence ?? null,
          ordered_digest: createHash('sha256').update(canonical, 'utf8').digest('hex'),
        },
      };
    }
    let raw = JSON.stringify(requestBody);
    if (token === sessionToken && requestBody && typeof requestBody === 'object' && !Array.isArray(requestBody)) {
      const unsignedRaw = JSON.stringify({ company_id: 'company-a', ...requestBody, device_id: deviceId });
      const signature = sign('sha256', Buffer.from(unsignedRaw), privateKey).toString('base64');
      raw = JSON.stringify({ ...JSON.parse(unsignedRaw), signature });
      raw = editRaw(raw);
    }
    return worker.fetch(new Request('https://worker.test/offline/verify-sales', {
      method: 'POST', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' }, body: raw,
    }), env);
  };
  return { call, sqlite, sessionToken, deviceId };
}

test('offline sale verification replays bounded input without writing transaction rows', async t => {
  const f = fixture(t);
  const before = f.sqlite.prepare('SELECT COUNT(*) AS count FROM sales').get().count;
  const vouchersBefore = f.sqlite.prepare('SELECT COUNT(*) AS count FROM vouchers').get().count;
  const voucherLinesBefore = f.sqlite.prepare('SELECT COUNT(*) AS count FROM voucher_lines').get().count;
  const stockBefore = f.sqlite.prepare('SELECT qty_remaining_milli, cost_remaining_paise FROM stock_lots WHERE id = 17').get();
  const response = await f.call({ batch_id: 'batch-1', business_date: '2026-12-15', cutoff_at: '2026-12-15T16:00:00+05:30', entries: [entry()] });
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), {
    batch_id: 'batch-1', business_date: '2026-12-15', verified_count: 1,
    matches: true, results: [{ client_ref: 'sale-1', matches: true, mismatches: [] }],
  });
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM sales').get().count, before);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM vouchers').get().count, vouchersBefore);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM voucher_lines').get().count, voucherLinesBefore);
  assert.deepEqual(f.sqlite.prepare('SELECT qty_remaining_milli, cost_remaining_paise FROM stock_lots WHERE id = 17').get(), stockBefore);
});

test('offline sale verification rejects a missing completeness manifest', async t => {
  const f = fixture(t);
  const response = await f.call({
    batch_id: 'batch-no-manifest',
    business_date: '2026-12-15',
    cutoff_at: '2026-12-15T16:00:00+05:30',
    entries: [entry()],
    manifest: null,
  });
  assert.equal(response.status, 400);
});

test('offline sale verification rejects sequence gaps and an altered ordered digest', async t => {
  const f = fixture(t);
  const base = { batch_id: 'batch-gap', business_date: '2026-12-15', cutoff_at: '2026-12-15T16:00:00+05:30' };
  const gap = await f.call({
    ...base,
    entries: [
      { ...entry('sale-a'), device_sequence: 7 },
      { ...entry('sale-b'), device_sequence: 9 },
    ],
  });
  assert.equal(gap.status, 400);

  const altered = await f.call({
    ...base,
    entries: [{ ...entry('sale-a'), device_sequence: 7 }],
    manifest: {
      device_id: f.deviceId,
      business_date: base.business_date,
      cutoff_at: base.cutoff_at,
      count: 1,
      first_sequence: 7,
      last_sequence: 7,
      ordered_digest: '0'.repeat(64),
    },
  });
  assert.equal(altered.status, 400);
});

test('offline sale verification rejects the public till credential', async t => {
  const response = await fixture(t).call({ entries: [] }, 'test-token');
  assert.equal(response.status, 401);
});

test('offline sale verification rejects legacy admin auth and invalid enrolled-device signatures', async t => {
  const f = fixture(t);
  const body = { batch_id: 'signed', business_date: '2026-12-15', cutoff_at: '2026-12-15T16:00:00+05:30', entries: [entry()] };
  const legacyAdmin = await f.call(body, 'admin-token-x');
  assert.equal(legacyAdmin.status, 401);
  const invalid = await f.call(body, f.sessionToken, raw => raw.replace(/"signature":"[^"]+"/, '"signature":"AAAA"'));
  assert.equal(invalid.status, 401);
  assert.match((await invalid.json()).error, /device signature/i);
  const altered = await f.call(body, f.sessionToken, raw => raw.replace('"batch_id":"signed"', '"batch_id":"altered"'));
  assert.equal(altered.status, 401);
  const revokeDevice = f.sqlite.prepare("UPDATE offline_sync_devices SET status = 'revoked', is_primary_writer = 0 WHERE company_id = ? AND device_id = ?");
  revokeDevice.run('company-a', f.deviceId);
  const demoted = await f.call(body);
  assert.equal(demoted.status, 401);
});

test('offline sale verification cannot load another company item or FIFO lots', async t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO products (id, name, price, stock, category, company_id, kind, gst_rate_bps, unit) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)').run('tea-other', 'Other company tea', 11800, 1, 'tea', 'company-b', 'good', 1800, 'PCS');
  const foreignSource = JSON.parse(source);
  foreignSource.items[0].id = 'tea-other';
  const foreignCalculation = JSON.parse(calculation);
  foreignCalculation.lines[0].product_id = 'tea-other';
  const response = await f.call({ batch_id: 'foreign-item', business_date: '2026-12-15', cutoff_at: '2026-12-15T16:00:00+05:30', entries: [
    { ...entry('foreign-sale'), source_json: JSON.stringify(foreignSource), calculation_json: JSON.stringify(foreignCalculation) },
  ] });
  assert.equal(response.status, 400);
});

test('offline sale verification rejects duplicate client references and calculation mismatches', async t => {
  const f = fixture(t);
  const duplicate = { batch_id: 'batch-1', business_date: '2026-12-15', entries: [
    entry('same'),
    entry('same'),
  ] };
  const rejected = await f.call(duplicate);
  assert.equal(rejected.status, 400);

  const wrong = JSON.parse(calculation);
  wrong.total_paise += 1;
  const response = await f.call({ batch_id: 'batch-2', business_date: '2026-12-15', cutoff_at: '2026-12-16T00:00:00+05:30', entries: [
    { ...entry('sale-2'), calculation_json: JSON.stringify(wrong) },
  ] });
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.matches, false);
  assert.deepEqual(body.results[0].mismatches, ['total_paise']);
});

test('offline sale verification accepts only its 16:00 or midnight IST checkpoint', async t => {
  const f = fixture(t);
  const base = { batch_id: 'batch-3', business_date: '2026-12-15', entries: [
    entry('sale-3'),
  ] };
  const notCheckpoint = await f.call({ ...base, cutoff_at: '2026-12-15T15:59:00+05:30' });
  assert.equal(notCheckpoint.status, 400);
  const wrongDay = await f.call({ ...base, cutoff_at: '2026-12-15T00:00:00+05:30' });
  assert.equal(wrongDay.status, 400);
});

test('day close requires and preserves the signed 16:00 checkpoint prefix', async t => {
  const f = fixture(t);
  const entryAt16 = entry('sale-prefix');
  const midnight = {
    batch_id: 'day-close', business_date: '2026-12-15',
    cutoff_at: '2026-12-16T00:00:00+05:30', entries: [entryAt16],
  };
  assert.equal((await f.call(midnight)).status, 409);

  const at16 = await f.call({
    ...midnight,
    batch_id: 'interim',
    cutoff_at: '2026-12-15T16:00:00+05:30',
  });
  assert.equal(at16.status, 200);
  assert.equal((await f.call(midnight)).status, 200);

  const omittedPrefix = await f.call({
    ...midnight,
    entries: [{ ...entry('different-sale'), device_sequence: 1 }],
  });
  assert.equal(omittedPrefix.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM offline_sale_verification_checkpoints').get().count, 2);
});

test('an empty sales day records both checkpoints with an empty digest', async t => {
  const f = fixture(t);
  const at16 = await f.call({
    batch_id: 'empty-interim', business_date: '2026-12-15',
    cutoff_at: '2026-12-15T16:00:00+05:30', entries: [],
  });
  assert.equal(at16.status, 200);
  assert.equal((await at16.json()).verified_count, 0);
  const close = await f.call({
    batch_id: 'empty-close', business_date: '2026-12-15',
    cutoff_at: '2026-12-16T00:00:00+05:30', entries: [],
  });
  assert.equal(close.status, 200);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM offline_sale_verification_checkpoints').get().count, 2);
});

test('offline sale verification catches a locally altered journal line and FIFO quantity', async t => {
  const f = fixture(t);
  const badVoucher = voucherLines.map(row => ({ ...row }));
  badVoucher[0].account_code = '1010';
  const journalResponse = await f.call({ batch_id: 'batch-4', business_date: '2026-12-15', cutoff_at: '2026-12-15T16:00:00+05:30', entries: [
    { ...entry('sale-4'), voucher_lines: badVoucher },
  ] });
  const journal = await journalResponse.json();
  assert.equal(journal.matches, false);
  assert.ok(journal.results[0].mismatches.includes('voucher_lines[0].account_code'));

  const badCost = fifoAllocations.map(row => ({ ...row, cost_paise: 1 }));
  const costResponse = await f.call({ batch_id: 'batch-4b', business_date: '2026-12-15', cutoff_at: '2026-12-15T16:00:00+05:30', entries: [
    { ...entry('sale-4b'), fifo_allocations: badCost },
  ] });
  assert.equal(costResponse.status, 400);

  const badFifo = fifoAllocations.map(row => ({ ...row, qty_milli: 999 }));
  const fifoResponse = await f.call({ batch_id: 'batch-5', business_date: '2026-12-15', cutoff_at: '2026-12-15T16:00:00+05:30', entries: [
    { ...entry('sale-5'), fifo_allocations: badFifo },
  ] });
  assert.equal(fifoResponse.status, 400);
});

test('offline sale verification consumes the trusted opening lots in chronological order', async t => {
  const f = fixture(t);
  const second = { ...entry('sale-2'), created_at_millis: Date.parse('2026-12-15T11:00:00+05:30') };
  const response = await f.call({ batch_id: 'batch-fifo-order', business_date: '2026-12-15', cutoff_at: '2026-12-15T16:00:00+05:30', entries: [entry('sale-1'), second] });
  assert.equal(response.status, 400);
  assert.equal(f.sqlite.prepare('SELECT qty_remaining_milli FROM stock_lots WHERE id = 17').get().qty_remaining_milli, 1500);
});

test('offline sale verification accepts a complete day with more than 100 sequential sales', async t => {
  const f = fixture(t);
  f.sqlite.prepare(
    'UPDATE stock_lots SET qty_in = ?, qty_remaining = ?, qty_in_milli = ?, qty_remaining_milli = ?, cost_in_paise = ?, cost_remaining_paise = ? WHERE id = ?',
  ).run(200, 200, 200_000, 200_000, 500000, 500000, 17);
  const entries = Array.from({ length: 101 }, (_, index) => ({
    ...entry('sale-' + (index + 1)),
    created_at_millis: Date.parse('2026-12-15T10:00:00+05:30') + index,
    device_sequence: index + 1,
  }));
  const response = await f.call(interim(entries));
  assert.equal(response.status, 200, await response.clone().text());
  const result = await response.json();
  assert.equal(result.verified_count, 101);
  assert.equal(result.matches, true);
  assert.equal(result.results.length, 101);
  const checkpoint = f.sqlite.prepare(
    'SELECT sale_count, first_sequence, last_sequence FROM offline_sale_verification_checkpoints',
  ).get();
  assert.deepEqual({ ...checkpoint }, { sale_count: 101, first_sequence: 1, last_sequence: 101 });
});

const interim = (entries = [entry()]) => ({
  batch_id: 'interim', business_date: '2026-12-15', cutoff_at: '2026-12-15T16:00:00+05:30', entries,
});
const close = entries => ({ ...interim(entries), batch_id: 'close', cutoff_at: '2026-12-16T00:00:00+05:30' });

test('a valid signature for a different or missing company cannot advance this company checkpoint', async t => {
  const f = fixture(t);
  for (const company_id of ['company-b', null, undefined]) {
    assert.equal((await f.call({ ...interim(), company_id })).status, 403);
  }
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM offline_sale_verification_checkpoints').get().n, 0);
});

test('checkpoint retries preserve the entire signed sale, even when totals and references are identical', async t => {
  const f = fixture(t);
  const original = interim();
  assert.equal((await f.call(original)).status, 200);
  assert.equal((await f.call({ ...original, batch_id: 'lost-response' })).status, 200);
  const changed = { ...entry(), source_json: JSON.stringify({ ...JSON.parse(source), party_name: 'Different' }) };
  assert.equal((await f.call(interim([changed]))).status, 409);
  assert.equal((await f.call(close([changed]))).status, 409);
  assert.equal((await f.call(close())).status, 200);
  assert.equal((await f.call(close())).status, 200);
  const evidence = f.sqlite.prepare('SELECT * FROM offline_sale_verification_checkpoints').all();
  assert.equal(evidence.length, 2);
  assert.doesNotMatch(JSON.stringify(evidence), /sale-1|Different|source_json|tea-1/);
});

test('day close cannot introduce an omitted pre-cutoff sale after an empty interim', async t => {
  const f = fixture(t);
  assert.equal((await f.call(interim([]))).status, 200);
  assert.equal((await f.call(close([entry()]))).status, 409);
  const after = { ...entry(), created_at_millis: Date.parse('2026-12-15T16:00:00.001+05:30') };
  assert.equal((await f.call(close([after]))).status, 200);
});

test('checkpoints reject non-calendar dates, unbounded batch IDs and invalid or oversized input', async t => {
  const f = fixture(t);
  for (const body of [
    { ...interim([]), business_date: '2026-02-30', cutoff_at: '2026-02-30T16:00:00+05:30' },
    { ...interim([]), batch_id: '' }, { ...interim([]), batch_id: 'x'.repeat(129) },
    interim([{ ...entry(), client_ref: ' ' }]),
    interim([{ ...entry(), created_at_millis: Date.parse('2026-12-15T16:00:00.001+05:30') }]),
  ]) assert.equal((await f.call(body)).status, 400);
  assert.equal((await f.call({ ...interim([]), extra: 'x'.repeat(3_500_001) })).status, 413);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM offline_sale_verification_checkpoints').get().n, 0);
});

test('a new device must begin at sequence one and cannot jump over an unclosed day', async t => {
  const f = fixture(t);
  assert.equal((await f.call(interim([{ ...entry(), device_sequence: 3 }]))).status, 409);
  assert.equal((await f.call(interim())).status, 200);
  const next = { ...interim([]), business_date: '2026-12-16', cutoff_at: '2026-12-16T16:00:00+05:30' };
  assert.equal((await f.call(next)).status, 409);
  assert.equal((await f.call(close())).status, 200);
  assert.equal((await f.call({ ...next, business_date: '2026-12-17', cutoff_at: '2026-12-17T16:00:00+05:30' })).status, 409);
  assert.equal((await f.call(next)).status, 200);
});

test('offline sale verification rejects a GST rate that differs from the sale-date history', async t => {
  const f = fixture(t);
  f.sqlite.prepare('UPDATE product_gst_rate_history SET gst_rate_bps = ? WHERE company_id = ? AND product_id = ? AND effective_from = ?').run(1200, 'company-a', 'tea-1', '2026-12-01');
  const response = await f.call({ batch_id: 'batch-wrong-gst', business_date: '2026-12-15', cutoff_at: '2026-12-15T16:00:00+05:30', entries: [entry()] });
  assert.equal(response.status, 200);
  const result = await response.json();
  assert.equal(result.matches, false);
  assert.ok(result.results[0].mismatches.includes('items[0].gst_rate_bps'));
});
