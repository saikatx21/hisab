import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const ADMIN = 'transfer-admin-token';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql', '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql', '0019_parties.sql',
  '0020_party_transactions.sql', '0021_party_invoices.sql',
  '0025_core_catalog_company_scope.sql', '0026_core_financial_company_scope.sql',
  '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql', '0046_security.sql',
  '0052_item_party_attribution.sql',
  '0053_company_purge_immutable_guard.sql', '0064_business_orders.sql',
  '0074_sales_document_kinds.sql', '0075_manual_journal_entries.sql',
  '0077_party_transfers.sql',
  '0081_party_receipt_numbering.sql',
  '0082_party_transaction_allocations.sql',
  '0083_party_settlement_discounts.sql',
  '0101_party_transaction_settlements.sql',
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

function addParty(sqlite, company, code, type, opening = 0) {
  const direction = opening ? (type === 'customer' ? 'dr' : 'cr') : 'none';
  return Number(sqlite.prepare(`
    INSERT INTO parties (company_id, code, name, party_type, opening_balance_paise, opening_balance_dir)
    VALUES (?, ?, ?, ?, ?, ?)
  `).run(company, code, code, type, opening, direction).lastInsertRowid);
}

const transfer = (from, to, clientRef = 'pt-transfer-1') => ({
  from_party_id: from, to_party_id: to, amount_paise: 5000,
  txn_date: '2026-12-14', narration: 'Balance reassignment', client_ref: clientRef,
});

test('customer transfer moves debtor attribution, posts balanced zero-net control lines and retries once', async t => {
  const f = fixture(t);
  const from = addParty(f.sqlite, 'company-a', 'CUST-A', 'customer', 20000);
  const to = addParty(f.sqlite, 'company-a', 'CUST-B', 'customer');
  const request = transfer(from, to);
  const response = await f.call('/party-transfers', { method: 'POST', body: request });
  assert.equal(response.status, 201);
  const created = await response.json();
  assert.equal(created.transfer_number, 'PT-26-27-00001');
  assert.equal(created.amount_paise, 5000);
  const lines = f.sqlite.prepare(`
    SELECT vl.account_code, vl.debit_paise, vl.credit_paise
      FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
     WHERE v.company_id = 'company-a' AND v.type = 'party_transfer' AND v.ref = 'pt-transfer-1'
     ORDER BY vl.id
  `).all();
  assert.deepEqual(lines.map(row => [row.account_code, row.debit_paise, row.credit_paise]), [
    ['1100', 5000, 0], ['1100', 0, 5000],
  ]);
  const retry = await f.call('/party-transfers', { method: 'POST', body: request });
  assert.equal((await retry.json()).duplicate, true);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS count FROM vouchers WHERE type = 'party_transfer'").get().count, 1);

  const balances = await f.call('/reports/party-balances?party_type=customer');
  const byId = new Map((await balances.json()).parties.map(row => [row.id, row.outstanding_paise]));
  assert.equal(byId.get(from), 15000);
  assert.equal(byId.get(to), 5000);
  const sourceLedger = await f.call(`/parties/${from}/ledger?as_of=2026-12-14`);
  const sourceEntries = (await sourceLedger.json()).entries;
  assert.equal(sourceEntries.at(-1).type, 'transfer_out');
  assert.equal(sourceEntries.at(-1).balance_paise, 15000);
  const destinationLedger = await f.call(`/parties/${to}/ledger?as_of=2026-12-14`);
  assert.equal((await destinationLedger.json()).entries.at(-1).type, 'transfer_in');
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS count FROM audit_log WHERE action = 'party.transfer'").get().count, 1);
});

test('supplier transfer reduces one payable and increases another without a cash line', async t => {
  const f = fixture(t);
  const from = addParty(f.sqlite, 'company-a', 'SUP-A', 'supplier', 20000);
  const to = addParty(f.sqlite, 'company-a', 'SUP-B', 'supplier');
  const response = await f.call('/party-transfers', { method: 'POST', body: transfer(from, to, 'supplier-transfer') });
  assert.equal(response.status, 201);
  const balances = await f.call('/reports/party-balances?party_type=supplier');
  const byId = new Map((await balances.json()).parties.map(row => [row.id, row.outstanding_paise]));
  assert.equal(byId.get(from), 15000);
  assert.equal(byId.get(to), 5000);
  const accounts = f.sqlite.prepare(`
    SELECT DISTINCT vl.account_code FROM voucher_lines vl
      JOIN vouchers v ON v.id = vl.voucher_id
     WHERE v.type = 'party_transfer' AND v.ref = 'supplier-transfer'
  `).all().map(row => row.account_code);
  assert.deepEqual(accounts, ['2000']);
});

test('transfer rejects cross-tenant, inactive, mixed-type and locked-year requests without posting', async t => {
  const f = fixture(t);
  const customer = addParty(f.sqlite, 'company-a', 'CUST-A', 'customer', 20000);
  const otherCustomer = addParty(f.sqlite, 'company-a', 'CUST-B', 'customer');
  const supplier = addParty(f.sqlite, 'company-a', 'SUP-A', 'supplier');
  const remote = addParty(f.sqlite, 'company-b', 'REMOTE', 'customer');
  const post = body => f.call('/party-transfers', { method: 'POST', body });
  assert.equal((await post(transfer(customer, remote, 'remote'))).status, 404);
  assert.equal((await post(transfer(customer, supplier, 'mixed'))).status, 409);
  f.sqlite.prepare('UPDATE parties SET is_active = 0 WHERE id = ?').run(otherCustomer);
  assert.equal((await post(transfer(customer, otherCustomer, 'inactive'))).status, 409);
  f.sqlite.prepare(`INSERT INTO financial_year_locks (company_id, fy, period_start, period_end)
    VALUES ('company-a', '26-27', '2026-04-01', '2027-03-31')`).run();
  const locked = await post(transfer(customer, supplier, 'locked'));
  assert.equal(locked.status, 409);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS count FROM vouchers WHERE type = 'party_transfer'").get().count, 0);
});

test('transfer validates amount/date/idempotency and register stays tenant-scoped', async t => {
  const f = fixture(t);
  const from = addParty(f.sqlite, 'company-a', 'CUST-A', 'customer', 20000);
  const to = addParty(f.sqlite, 'company-a', 'CUST-B', 'customer');
  const bad = transfer(from, to, 'bad');
  assert.equal((await f.call('/party-transfers', { method: 'POST', body: { ...bad, amount_paise: 0 } })).status, 400);
  assert.equal((await f.call('/party-transfers', { method: 'POST', body: { ...bad, txn_date: '2026-02-30' } })).status, 400);
  assert.equal((await f.call('/party-transfers', { method: 'POST', body: bad, token: 'till-token' })).status, 401);
  const created = await f.call('/party-transfers', { method: 'POST', body: transfer(from, to) });
  assert.equal(created.status, 201);
  assert.equal((await f.call('/party-transfers', { method: 'POST', body: { ...transfer(from, to), amount_paise: 6000 } })).status, 409);
  assert.equal((await f.callAs('company-b')('/party-transfers')).status, 200);
  assert.deepEqual((await (await f.callAs('company-b')('/party-transfers')).json()).transfers, []);
});
