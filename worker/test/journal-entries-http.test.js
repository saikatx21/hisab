import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const ADMIN = 'journal-admin-token';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql', '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql', '0019_parties.sql',
  '0025_core_catalog_company_scope.sql', '0026_core_financial_company_scope.sql',
  '0039_new_ledger_accounts.sql',
  '0046_security.sql', '0053_company_purge_immutable_guard.sql',
  '0064_business_orders.sql', '0074_sales_document_kinds.sql',
  '0075_manual_journal_entries.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, companyId = 'company-a') {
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
        for (let index = 0; index < statements.length; index += 1) {
          try { results.push(await statements[index].run()); }
          catch (error) { throw new Error(`batch statement ${index}: ${error.message}`, { cause: error }); }
        }
        sqlite.exec('COMMIT');
        return results;
      } catch (error) { sqlite.exec('ROLLBACK'); throw error; }
    },
  };
  const callAs = tenant => (path, { method = 'GET', body, token = ADMIN } = {}) => worker.fetch(
    new Request(`https://worker.test${path}`, {
      method,
      headers: { Authorization: `Bearer ${token}`, ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
      body: body === undefined ? undefined : JSON.stringify(body),
    }),
    { DB, COMPANY_ID: tenant, POS_ADMIN_TOKEN: ADMIN },
  );
  return { sqlite, call: callAs(companyId), callAs };
}

const entry = (clientRef = 'journal-1') => ({
  client_ref: clientRef,
  entry_date: '2026-12-14',
  narration: 'Depreciation adjustment',
  lines: [
    { account_code: '5200', debit_paise: 12500 },
    { account_code: '5400', debit_paise: 7500 },
    { account_code: '3000', credit_paise: 20000 },
  ],
});

test('manual journal posts balanced lines, audit and a gap-free FY number; exact retry is idempotent', async t => {
  const f = fixture(t);
  const response = await f.call('/journal-entries', { method: 'POST', body: entry() });
  assert.equal(response.status, 201);
  const created = await response.json();
  assert.equal(created.entry_number, 'JV/26-27/000001');
  assert.equal(created.total_paise, 20000);
  const totals = f.sqlite.prepare(`
    SELECT SUM(debit_paise) AS debit, SUM(credit_paise) AS credit
      FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
     WHERE v.company_id = 'company-a' AND v.type = 'journal' AND v.ref = 'journal-1'
  `).get();
  assert.equal(totals.debit, 20000);
  assert.equal(totals.credit, 20000);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS count FROM audit_log WHERE action = 'journal.create'").get().count, 1);

  f.sqlite.prepare(`INSERT INTO financial_year_locks (company_id, fy, period_start, period_end)
    VALUES ('company-a', '26-27', '2026-04-01', '2027-03-31')`).run();
  const retry = await f.call('/journal-entries', { method: 'POST', body: entry() });
  assert.equal((await retry.json()).duplicate, true);
  const changed = await f.call('/journal-entries', { method: 'POST', body: { ...entry(), narration: 'Changed' } });
  assert.equal(changed.status, 409);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS count FROM vouchers WHERE type = 'journal'").get().count, 1);
});

test('manual journal rejects control accounts, unbalanced rows, invalid dates and till access', async t => {
  const f = fixture(t);
  assert.equal((await f.call('/journal-entries', { method: 'POST', body: {
    ...entry('cash-control'), lines: [
      { account_code: '1010', debit_paise: 100 }, { account_code: '5200', credit_paise: 100 },
    ],
  } })).status, 400);
  assert.equal((await f.call('/journal-entries', { method: 'POST', body: {
    ...entry('unbalanced'), lines: [
      { account_code: '5200', debit_paise: 101 }, { account_code: '3000', credit_paise: 100 },
    ],
  } })).status, 400);
  assert.equal((await f.call('/journal-entries', { method: 'POST', body: {
    ...entry('bad-date'), entry_date: '2026-02-30',
  } })).status, 400);
  assert.equal((await f.call('/journal-entries', { method: 'POST', body: entry('till'), token: 'till-token' })).status, 401);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM vouchers').get().count, 0);
});

test('manual journal refuses a locked financial year without consuming a number or posting', async t => {
  const f = fixture(t);
  f.sqlite.prepare(`INSERT INTO financial_year_locks (company_id, fy, period_start, period_end)
    VALUES ('company-a', '26-27', '2026-04-01', '2027-03-31')`).run();
  const response = await f.call('/journal-entries', { method: 'POST', body: entry('locked-fy') });
  assert.equal(response.status, 409);
  assert.equal((await response.json()).error, 'financial year is locked');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM vouchers').get().count, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM manual_journal_sequences').get().count, 0);
});

test('manual journal register and accounts stay company-scoped', async t => {
  const f = fixture(t);
  const response = await f.call('/journal-entries', { method: 'POST', body: entry('company-a-jv') });
  assert.equal(response.status, 201);
  const otherTenant = f.callAs('company-b');
  assert.deepEqual(await (await otherTenant('/journal-entries')).json(), []);
  const accounts = await (await f.call('/journal-accounts')).json();
  assert.ok(accounts.some(account => account.code === '5200'));
  assert.ok(!accounts.some(account => account.code === '1010' || account.code === '1100'));
});
