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
  '0106_company_ledger_accounts.sql',
  '0107_tally_chart_account_groups.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));
const localJournalFenceMigration = readFileSync(
  new URL('../migrations/0091_local_primary_writer_journals_fence.sql', import.meta.url), 'utf8',
);

function fixture(t, companyId = 'company-a') {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  sqlite.exec('CREATE TABLE offline_sync_device_events (company_id TEXT NOT NULL, after_json TEXT NOT NULL)');
  sqlite.exec(localJournalFenceMigration);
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

test('manual journal accepts system ledgers and rejects unbalanced rows, invalid dates and till access', async t => {
  const f = fixture(t);
  const cash = await f.call('/journal-entries', { method: 'POST', body: {
    ...entry('cash-control'), lines: [
      { account_code: '1000', debit_paise: 100 }, { account_code: '5200', credit_paise: 100 },
    ],
  } });
  assert.equal(cash.status, 201);
  const cashBody = await cash.json();
  assert.equal(cashBody.total_paise, 100);
  const postedCash = f.sqlite.prepare(`
    SELECT SUM(vl.debit_paise) AS debit, SUM(vl.credit_paise) AS credit
      FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
     WHERE v.company_id = 'company-a' AND v.type = 'journal' AND v.ref = 'cash-control'
  `).get();
  assert.equal(postedCash.debit, 100);
  assert.equal(postedCash.credit, 100);
  const bank = await f.call('/journal-entries', { method: 'POST', body: {
    ...entry('bank-control'), lines: [
      { account_code: '1010', debit_paise: 200 }, { account_code: '5200', credit_paise: 200 },
    ],
  } });
  assert.equal(bank.status, 201);
  assert.equal((await bank.json()).total_paise, 200);
  assert.equal((await f.call('/journal-entries', { method: 'POST', body: {
    ...entry('unbalanced'), lines: [
      { account_code: '5200', debit_paise: 101 }, { account_code: '3000', credit_paise: 100 },
    ],
  } })).status, 400);
  assert.equal((await f.call('/journal-entries', { method: 'POST', body: {
    ...entry('bad-date'), entry_date: '2026-02-30',
  } })).status, 400);
  assert.equal((await f.call('/journal-entries', { method: 'POST', body: entry('till'), token: 'till-token' })).status, 401);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM vouchers').get().count, 2);
});

test('journal accounts are created under a company head and cannot cross tenants', async t => {
  const f = fixture(t, 'company-a');
  const response = await f.call('/journal-accounts', {
    method: 'POST', body: { name: 'Local Travel', parent_code: '5510' },
  });
  assert.equal(response.status, 201);
  const created = await response.json();
  assert.equal(created.name, 'Local Travel');
  assert.equal(created.parent_code, '5510');
  assert.equal(created.type, 'expense');
  assert.equal(f.sqlite.prepare('SELECT company_id FROM accounts WHERE code = ?').get(created.code).company_id, 'company-a');
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) count FROM audit_log WHERE action = 'ledger_account.create' AND entity_id = ?").get(created.code).count, 1);

  const companyAAccounts = await (await f.call('/journal-accounts')).json();
  assert.ok(companyAAccounts.some(account => account.code === created.code));
  const companyBAccounts = await (await f.callAs('company-b')('/journal-accounts')).json();
  assert.ok(!companyBAccounts.some(account => account.code === created.code));
  const foreignParent = await f.callAs('company-b')('/journal-accounts', {
    method: 'POST', body: { name: 'Wrong Tenant Child', parent_code: created.code },
  });
  assert.equal(foreignParent.status, 400);
  const duplicateName = await f.call('/journal-accounts', {
    method: 'POST', body: { name: 'local travel', parent_code: '5520' },
  });
  assert.equal(duplicateName.status, 409);
  const ledgerParent = await f.call('/journal-accounts', {
    method: 'POST', body: { name: 'Child under a ledger', parent_code: '5400' },
  });
  assert.equal(ledgerParent.status, 400);

  const crossTenantPost = await f.callAs('company-b')('/journal-entries', {
    method: 'POST', body: { ...entry('cross-company-account'), lines: [
      { account_code: created.code, debit_paise: 100 },
      { account_code: '3000', credit_paise: 100 },
    ] },
  });
  assert.equal(crossTenantPost.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) count FROM vouchers').get().count, 0);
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
  const counter = await f.call('/offline/journal-counter?business_date=2026-12-14');
  assert.equal((await counter.json()).is_locked, true);
});

test('manual journal register and accounts stay company-scoped', async t => {
  const f = fixture(t);
  const response = await f.call('/journal-entries', { method: 'POST', body: entry('company-a-jv') });
  assert.equal(response.status, 201);
  const otherTenant = f.callAs('company-b');
  assert.deepEqual(await (await otherTenant('/journal-entries')).json(), []);
  const accounts = await (await f.call('/journal-accounts')).json();
  assert.ok(accounts.some(account => account.code === '5200'));
  assert.ok(accounts.some(account => account.code === '1010'));
  assert.ok(accounts.some(account => account.code === '1100'));
});

test('chart exposes all 28 Tally groups and creates a ledger under a subgroup', async t => {
  const f = fixture(t);
  const response = await f.call('/journal-accounts');
  assert.equal(response.status, 200);
  const accounts = await response.json();
  const groups = accounts.filter(account => account.is_group === 1);
  assert.equal(groups.length, 28);
  const expected = [
    'Branch / Divisions', 'Capital Account', 'Current Assets', 'Current Liabilities',
    'Fixed Assets', 'Investments', 'Loans (Liability)', 'Misc. Expenses (ASSET)',
    'Suspense A/c', 'Direct Expenses', 'Direct Incomes', 'Indirect Expenses',
    'Indirect Incomes', 'Purchase Accounts', 'Sales Accounts', 'Reserves & Surplus',
    'Bank OD A/c', 'Secured Loans', 'Unsecured Loans', 'Duties & Taxes', 'Provisions',
    'Sundry Creditors', 'Bank Accounts', 'Cash-in-Hand', 'Deposits (Asset)',
    'Loans & Advances (Asset)', 'Stock-in-Hand', 'Sundry Debtors',
  ];
  assert.deepEqual(groups.map(group => group.name).sort(), expected.sort());
  const bankAccounts = groups.find(group => group.name === 'Bank Accounts');
  assert.equal(bankAccounts.parent_code, groups.find(group => group.name === 'Current Assets').code);
  const created = await f.call('/journal-accounts', {
    method: 'POST', body: { name: 'North Branch Current Account', parent_code: bankAccounts.code },
  });
  assert.equal(created.status, 201);
  const account = await created.json();
  assert.equal(account.is_group, 0);
  assert.equal(account.parent_code, bankAccounts.code);

  const groupJournal = await f.call('/journal-entries', {
    method: 'POST', body: { ...entry('group-post'), lines: [
      { account_code: bankAccounts.code, debit_paise: 100 },
      { account_code: '5200', credit_paise: 100 },
    ] },
  });
  assert.equal(groupJournal.status, 400);
});

test('offline journal counter is company-scoped and advances with posted journals', async t => {
  const f = fixture(t);
  const before = await f.call('/offline/journal-counter?business_date=2026-12-14');
  assert.deepEqual(await before.json(), {
    business_date: '2026-12-14', financial_year: '26-27', fy_start: '04-01', next_number: 1, is_locked: false,
  });
  assert.equal((await f.call('/journal-entries', { method: 'POST', body: entry() })).status, 201);
  const after = await f.call('/offline/journal-counter?business_date=2026-12-14');
  assert.equal((await after.json()).next_number, 2);
  const other = await f.callAs('company-b')('/offline/journal-counter?business_date=2026-12-14');
  assert.equal((await other.json()).next_number, 1);
  assert.equal((await f.call('/offline/journal-counter?business_date=2026-02-30')).status, 400);
});

test('primary local writer permanently fences legacy manual journal numbering', async t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('company-a', JSON.stringify({ is_primary_writer: true }));
  const response = await f.call('/journal-entries', { method: 'POST', body: entry('blocked-journal') });
  assert.equal(response.status, 409);
  assert.deepEqual(await response.json(), { error: 'local_primary_writer_owns_journals' });
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS count FROM manual_journal_entries').get().count, 0);
  assert.throws(() => f.sqlite.prepare(`
    INSERT INTO manual_journal_entries
      (id, company_id, client_ref, financial_year, serial_number, entry_number, entry_date, narration, request_fingerprint)
    VALUES ('j1', 'company-a', 'blocked-journal', '26-27', 1, 'JV/26-27/000001', '2026-12-14', 'Blocked', '{}')
  `).run(), /local_primary_writer_owns_journals/);
});
