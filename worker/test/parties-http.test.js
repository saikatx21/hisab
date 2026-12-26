/**
 * Party master routes (Phase 6), against the current company-scoped party schema.
 *
 * These prove the routes validate, scope by company, enforce the session/admin
 * boundary, create parties with and without an opening balance, post the
 * opening-balance voucher through the ledger (balanced, trial balance net 0),
 * stay idempotent on the party code, and keep the opening balance immutable
 * (a PATCH cannot touch it).
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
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
  '0019_parties.sql',
  '0046_security.sql',
  '0055_party_network_invites.sql',
  '0020_party_transactions.sql',
  '0021_party_invoices.sql',
  '0022_stock_adjustments.sql',
  '0023_party_groups.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0040_locations.sql', '0049_import_template_fields.sql',
  '0050_quantity_milliunits.sql', '0051_stock_adjustment_quantity_milli.sql',
  '0052_item_party_attribution.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, companyId = 'shop-a') {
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
      } catch (error) {
        sqlite.exec('ROLLBACK');
        throw error;
      }
    },
  };
  const env = { DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN };
  const call = (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const makeParty = (f, extra = {}, token = ADMIN) => f.call('/parties', {
  method: 'POST',
  token,
  body: { code: 'ACME', name: 'ACME Corp', party_type: 'customer', ...extra },
});

const trialNet = sqlite => {
  const row = sqlite.prepare(
    'SELECT COALESCE(SUM(debit_paise),0) dr, COALESCE(SUM(credit_paise),0) cr FROM voucher_lines'
  ).get();
  return row.dr - row.cr;
};

// --- create / read ----------------------------------------------------------

test('a party with no opening balance is created and posts nothing', async t => {
  const f = fixture(t);
  const res = await makeParty(f);
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  assert.ok(body.id > 0);
  assert.equal(body.party.opening_balance_dir, 'none');

  const vouchers = f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n;
  assert.equal(vouchers, 0, 'no opening balance => no voucher');

  const list = await (await f.call('/parties')).json();
  assert.equal(list.length, 1);
  assert.equal(list[0].code, 'ACME');
});

test('GET /parties/:id returns the party, 404 for unknown', async t => {
  const f = fixture(t);
  const { id } = await (await makeParty(f)).json();
  const got = await (await f.call(`/parties/${id}`)).json();
  assert.equal(got.code, 'ACME');
  const missing = await f.call('/parties/9999');
  assert.equal(missing.status, 404);
});

test('parties can be filtered by type', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'CUST', party_type: 'customer' });
  await makeParty(f, { code: 'SUPP', name: 'Supp Co', party_type: 'supplier' });
  const customers = await (await f.call('/parties?party_type=customer')).json();
  assert.equal(customers.length, 1);
  assert.equal(customers[0].code, 'CUST');
});

// --- opening-balance posting ------------------------------------------------

test('a customer opening balance posts Dr Debtors / Cr Opening Balance Equity', async t => {
  const f = fixture(t);
  const res = await makeParty(f, {
    opening_balance_paise: 118000, opening_balance_dir: 'dr', opening_balance_as_on: '2026-04-01',
  });
  assert.equal(res.status, 201, await res.text());

  const line = (code, col) => f.sqlite.prepare(
    `SELECT COALESCE(SUM(${col}),0) v FROM voucher_lines WHERE account_code = ?`
  ).get(code).v;
  assert.equal(line('1100', 'debit_paise'), 118000, 'Debtors debited');
  assert.equal(line('3200', 'credit_paise'), 118000, 'Opening Balance Equity credited');
  assert.equal(trialNet(f.sqlite), 0, 'trial balance nets to zero');

  const v = f.sqlite.prepare("SELECT type, ref FROM vouchers").get();
  assert.equal(v.type, 'party_opening_balance');
  assert.equal(v.ref, 'OB-ACME');
});

test('a supplier opening balance posts Cr Creditors / Dr Opening Balance Equity', async t => {
  const f = fixture(t);
  const res = await makeParty(f, {
    code: 'SUP-1', name: 'Supplier One', party_type: 'supplier',
    opening_balance_paise: 250000, opening_balance_dir: 'cr', opening_balance_as_on: '2026-04-01',
  });
  assert.equal(res.status, 201, await res.text());
  const line = (code, col) => f.sqlite.prepare(
    `SELECT COALESCE(SUM(${col}),0) v FROM voucher_lines WHERE account_code = ?`
  ).get(code).v;
  assert.equal(line('2000', 'credit_paise'), 250000, 'Creditors credited');
  assert.equal(line('3200', 'debit_paise'), 250000, 'Opening Balance Equity debited');
  assert.equal(trialNet(f.sqlite), 0);
});

test('creating a party is idempotent on code (duplicate => 409, one voucher)', async t => {
  const f = fixture(t);
  const first = await makeParty(f, {
    opening_balance_paise: 5000, opening_balance_dir: 'dr', opening_balance_as_on: '2026-04-01',
  });
  assert.equal(first.status, 201);
  const dup = await makeParty(f, {
    opening_balance_paise: 5000, opening_balance_dir: 'dr', opening_balance_as_on: '2026-04-01',
  });
  assert.equal(dup.status, 409, await dup.text());
  const vouchers = f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n;
  assert.equal(vouchers, 1, 'the rejected duplicate posted no second voucher');
  const parties = f.sqlite.prepare('SELECT COUNT(*) n FROM parties').get().n;
  assert.equal(parties, 1);
});

test('an invalid opening balance is rejected before anything is written', async t => {
  const f = fixture(t);
  // dr direction with a zero amount is inconsistent
  const res = await makeParty(f, { opening_balance_dir: 'dr', opening_balance_paise: 0, opening_balance_as_on: '2026-04-01' });
  assert.equal(res.status, 400, await res.text());
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM parties').get().n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, 0);
});

// --- authorization ----------------------------------------------------------

test('the till token cannot create or read parties', async t => {
  const f = fixture(t);
  const create = await makeParty(f, {}, TOKEN);
  assert.equal(create.status, 401, 'till cannot create a party');
  const read = await f.call('/parties', { token: TOKEN });
  assert.equal(read.status, 401, 'till cannot list parties');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM parties').get().n, 0);
});

// --- patch ------------------------------------------------------------------

test('PATCH updates master-data fields but refuses opening-balance edits', async t => {
  const f = fixture(t);
  const { id } = await (await makeParty(f, {
    opening_balance_paise: 5000, opening_balance_dir: 'dr', opening_balance_as_on: '2026-04-01',
  })).json();

  const ok = await f.call(`/parties/${id}`, { method: 'PATCH', body: { name: 'ACME Renamed', credit_days: 45 } });
  assert.equal(ok.status, 200, await ok.text());
  const row = await (await f.call(`/parties/${id}`)).json();
  assert.equal(row.name, 'ACME Renamed');
  assert.equal(row.credit_days, 45);

  const rejected = await f.call(`/parties/${id}`, { method: 'PATCH', body: { opening_balance_paise: 999999 } });
  assert.equal(rejected.status, 400, 'opening balance is immutable');
  const after = await (await f.call(`/parties/${id}`)).json();
  assert.equal(after.opening_balance_paise, 5000, 'opening balance unchanged');
  // and the ledger still balances with exactly the original single voucher
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, 1);
  assert.equal(trialNet(f.sqlite), 0);
});

test('PATCH clears a party GSTIN when the editor submits a blank value', async t => {
  const f = fixture(t);
  f.env.FIELD_ENCRYPTION_KEY = Buffer.from('0'.repeat(32)).toString('base64');
  const { id } = await (await makeParty(f, {
    gstin: '27AAPFU0939F1ZV',
  })).json();

  const cleared = await f.call(`/parties/${id}`, {
    method: 'PATCH', body: { gstin: '' },
  });
  assert.equal(cleared.status, 200, await cleared.text());
  const row = await (await f.call(`/parties/${id}`)).json();
  assert.equal(row.gstin, null);
});

// --- tenant isolation -------------------------------------------------------

test('parties are scoped per company', async t => {
  const a = fixture(t, 'shop-a');
  const b = fixture(t, 'shop-b');
  await makeParty(a, { code: 'SHARED' });
  // Same code is reusable in another company (unique is per company).
  const inB = await makeParty(b, { code: 'SHARED' });
  assert.equal(inB.status, 201);
  const aList = await (await a.call('/parties')).json();
  const bList = await (await b.call('/parties')).json();
  assert.equal(aList.length, 1);
  assert.equal(bList.length, 1);
});


// --- migration shape --------------------------------------------------------

test('0019 creates the parties table, its indexes and the Opening Balance Equity account', t => {
  const f = fixture(t);
  const tables = f.sqlite.prepare(
    "SELECT name FROM sqlite_master WHERE type='table' AND name='parties'"
  ).all().map(r => r.name);
  assert.deepEqual(tables, ['parties']);

  const indexes = f.sqlite.prepare(
    "SELECT name FROM sqlite_master WHERE type='index' AND name LIKE 'idx_parties_%'"
  ).all().map(r => r.name).sort();
  assert.deepEqual(indexes, ['idx_parties_company_code', 'idx_parties_company_group', 'idx_parties_company_type']);

  const acc = f.sqlite.prepare("SELECT name, type FROM accounts WHERE code = '3200'").get();
  assert.equal(acc.name, 'Opening Balance Equity');
  assert.equal(acc.type, 'equity');
});

test('applying the chain through 0019 posts nothing by itself', t => {
  const f = fixture(t);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM voucher_lines').get().n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM parties').get().n, 0);
});

test('the DB CHECK rejects a none direction with a positive amount', t => {
  const f = fixture(t);
  assert.throws(() => f.sqlite.prepare(
    `INSERT INTO parties (company_id, code, name, party_type, opening_balance_paise, opening_balance_dir)
     VALUES ('c', 'X', 'X', 'customer', 100, 'none')`
  ).run(), /CHECK|constraint/i);
});


// --- party groups -----------------------------------------------------------

test('a party group is created and listed', async t => {
  const f = fixture(t);
  const res = await f.call('/party-groups', { method: 'POST', body: { name: 'South Zone', label: 'region' } });
  const body = await res.json();
  assert.equal(res.status, 201, JSON.stringify(body));
  const list = await (await f.call('/party-groups')).json();
  assert.equal(list.length, 1);
  assert.equal(list[0].name, 'South Zone');
  assert.equal(list[0].label, 'region');
});

test('a duplicate group name is a 409', async t => {
  const f = fixture(t);
  await f.call('/party-groups', { method: 'POST', body: { name: 'G1' } });
  const dup = await f.call('/party-groups', { method: 'POST', body: { name: 'G1' } });
  assert.equal(dup.status, 409);
});

test('a party is assigned to a group via PATCH and filtered by group', async t => {
  const f = fixture(t);
  const grp = await (await f.call('/party-groups', { method: 'POST', body: { name: 'VIP' } })).json();
  await makeParty(f, { code: 'C1', name: 'Alice' });
  await makeParty(f, { code: 'C2', name: 'Bob' });
  const c1 = f.sqlite.prepare("SELECT id FROM parties WHERE code='C1'").get().id;

  const patch = await f.call(`/parties/${c1}`, { method: 'PATCH', body: { group_id: grp.id } });
  assert.equal(patch.status, 200, await patch.text());

  const inGroup = await (await f.call(`/parties?group_id=${grp.id}`)).json();
  assert.equal(inGroup.length, 1);
  assert.equal(inGroup[0].code, 'C1');
  assert.equal(inGroup[0].group_id, grp.id);
});

test('assigning an unknown group is a 404; group_id can be cleared with null', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'C1', name: 'Alice' });
  const c1 = f.sqlite.prepare("SELECT id FROM parties WHERE code='C1'").get().id;
  const bad = await f.call(`/parties/${c1}`, { method: 'PATCH', body: { group_id: 9999 } });
  assert.equal(bad.status, 404);
  const grp = await (await f.call('/party-groups', { method: 'POST', body: { name: 'G' } })).json();
  await f.call(`/parties/${c1}`, { method: 'PATCH', body: { group_id: grp.id } });
  const cleared = await f.call(`/parties/${c1}`, { method: 'PATCH', body: { group_id: null } });
  assert.equal(cleared.status, 200);
  const row = await (await f.call(`/parties/${c1}`)).json();
  assert.equal(row.group_id, null);
});

test('group_id cannot be set at party creation', async t => {
  const f = fixture(t);
  const grp = await (await f.call('/party-groups', { method: 'POST', body: { name: 'G' } })).json();
  const res = await makeParty(f, { code: 'C1', name: 'Alice', group_id: grp.id });
  assert.equal(res.status, 400, await res.text());
});

test('the till token cannot create party groups', async t => {
  const f = fixture(t);
  const res = await f.call('/party-groups', { token: TOKEN, method: 'POST', body: { name: 'X' } });
  assert.equal(res.status, 401);
});
