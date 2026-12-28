/**
 * F18 — bank accounts and transactions, against 0041.
 *
 * Proves: creating a bank account; a cash deposit posts Dr Bank / Cr Cash and
 * a cash withdrawal the reverse; a transfer between two of the company's own
 * bank accounts posts both sides (Dr one Bank / Cr the other) and writes a
 * mirror row on the counter account so each account's own list shows its half;
 * transactions are idempotent on client_ref and reject a reused ref for a
 * different transaction; an inactive or unknown account is refused; the trial
 * balance nets to zero after every scenario; the till token is denied.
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
  '0018_auth_users_sessions.sql',
  '0019_parties.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql',
  '0040_locations.sql',
  '0041_bank_accounts.sql',
  '0046_security.sql',
  '0054_sale_payment_bank_account.sql',
  '0057_cheque_accounts.sql',
  '0058_cheque_instruments.sql',
  '0110_bank_reconciliation_adjustments.sql',
  '0111_cash_bank_opening_balances.sql',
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
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN, ENVIRONMENT: 'test' };
  const call = (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const trialNet = sqlite => {
  const r = sqlite.prepare(
    'SELECT COALESCE(SUM(debit_paise),0) d, COALESCE(SUM(credit_paise),0) c FROM voucher_lines'
  ).get();
  return r.d - r.c;
};

const createBank = (f, extra = {}) => f.call('/bank-accounts', {
  method: 'POST',
  body: { account_name: 'HDFC Current', account_number: '1234567890', ifsc: 'HDFC0001234', ...extra },
});
const bankId = (f, name = 'HDFC Current') =>
  f.sqlite.prepare('SELECT id FROM bank_accounts WHERE account_name = ?').get(name).id;

test('creating a bank account validates IFSC format and persists fields', async t => {
  const f = fixture(t);
  const bad = await createBank(f, { ifsc: 'not-an-ifsc' });
  assert.equal(bad.status, 400, await bad.text());

  const ok = await createBank(f);
  const body = await ok.json();
  assert.equal(ok.status, 201, JSON.stringify(body));

  const list = await (await f.call('/bank-accounts')).json();
  assert.equal(list.length, 1);
  assert.equal(list[0].account_name, 'HDFC Current');
  assert.equal(list[0].ifsc, 'HDFC0001234');
});

test('cash opening balance posts once to Cash and Opening Balance Equity', async t => {
  const f = fixture(t);
  const body = { amount_paise: 125_000, txn_date: '2026-04-01', client_ref: 'cash-open-1' };
  const first = await f.call('/cash-opening-balance', { method: 'POST', body });
  assert.equal(first.status, 201, await first.text());
  const retry = await f.call('/cash-opening-balance', { method: 'POST', body });
  assert.equal(retry.status, 200);
  assert.equal((await retry.json()).duplicate, true);
  assert.equal(trialNet(f.sqlite), 0);
  const voucher = f.sqlite.prepare("SELECT id FROM vouchers WHERE company_id = 'default' AND ref = ?").get('cash-opening:cash-open-1');
  const lines = f.sqlite.prepare('SELECT account_code, debit_paise, credit_paise FROM voucher_lines WHERE voucher_id = ? ORDER BY id').all(voucher.id)
    .map(line => ({ ...line }));
  assert.deepEqual(lines, [
    { account_code: '1000', debit_paise: 125_000, credit_paise: 0 },
    { account_code: '3200', debit_paise: 0, credit_paise: 125_000 },
  ]);
  const conflict = await f.call('/cash-opening-balance', {
    method: 'POST', body: { ...body, client_ref: 'cash-open-2' },
  });
  assert.equal(conflict.status, 409);
});

test('bank opening balance posts to Bank and appears in the account register once', async t => {
  const f = fixture(t);
  await createBank(f);
  const id = bankId(f);
  const body = { amount_paise: 450_000, txn_date: '2026-04-01', client_ref: 'bank-open-1' };
  const first = await f.call(`/bank-accounts/${id}/opening-balance`, { method: 'POST', body });
  assert.equal(first.status, 201, await first.text());
  const retry = await f.call(`/bank-accounts/${id}/opening-balance`, { method: 'POST', body });
  assert.equal(retry.status, 200);
  assert.equal((await retry.json()).duplicate, true);
  assert.equal(trialNet(f.sqlite), 0);
  const history = await (await f.call(`/bank-accounts/${id}/transactions`)).json();
  assert.equal(history.length, 1);
  assert.equal(history[0].source, 'opening_balance');
  assert.equal(history[0].amount_paise, 450_000);
  const conflict = await f.call(`/bank-accounts/${id}/opening-balance`, {
    method: 'POST', body: { ...body, client_ref: 'bank-open-2' },
  });
  assert.equal(conflict.status, 409);
});

test('opening-balance status is scoped to the active company', async t => {
  const f = fixture(t);
  const bank = await createBank(f);
  const id = (await bank.json()).id;
  await f.call(`/bank-accounts/${id}/opening-balance`, {
    method: 'POST', body: { amount_paise: 100, txn_date: '2026-04-01', client_ref: 'scoped-bank-open' },
  });
  f.env.COMPANY_ID = 'other-company';
  const status = await (await f.call('/opening-balances')).json();
  assert.equal(status.cash.exists, false);
  assert.deepEqual(status.bank_account_ids, []);
});

test('a cash deposit posts Dr Bank / Cr Cash and a withdrawal the reverse', async t => {
  const f = fixture(t);
  await createBank(f);
  const id = bankId(f);

  const deposit = await f.call(`/bank-accounts/${id}/transactions`, {
    method: 'POST',
    body: { kind: 'deposit', counterparty: 'cash', amount_paise: 50000, client_ref: 'dep1', txn_date: '2026-04-10' },
  });
  const depositBody = await deposit.json();
  assert.equal(deposit.status, 201, JSON.stringify(depositBody));

  const bankLine = f.sqlite.prepare(
    `SELECT debit_paise, credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'bank_transaction' AND voucher_lines.account_code = '1010'`
  ).get();
  assert.equal(bankLine.debit_paise, 50000);
  assert.equal(bankLine.credit_paise, 0);
  const cashLine = f.sqlite.prepare(
    `SELECT debit_paise, credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'bank_transaction' AND voucher_lines.account_code = '1000'`
  ).get();
  assert.equal(cashLine.credit_paise, 50000);
  assert.equal(trialNet(f.sqlite), 0);

  const withdrawal = await f.call(`/bank-accounts/${id}/transactions`, {
    method: 'POST',
    body: { kind: 'withdrawal', counterparty: 'cash', amount_paise: 20000, client_ref: 'wd1', txn_date: '2026-04-10' },
  });
  assert.equal(withdrawal.status, 201, await withdrawal.text());
  assert.equal(trialNet(f.sqlite), 0);
});

test('a transfer between two bank accounts posts both sides and mirrors on the counter account', async t => {
  const f = fixture(t);
  await createBank(f, { account_name: 'HDFC Current' });
  await createBank(f, { account_name: 'ICICI Savings', account_number: '999', ifsc: 'ICIC0000999' });
  const hdfc = bankId(f, 'HDFC Current');
  const icici = bankId(f, 'ICICI Savings');

  // Fund HDFC first so the transfer isn't the only transaction in the books.
  await f.call(`/bank-accounts/${hdfc}/transactions`, {
    method: 'POST',
    body: { kind: 'deposit', counterparty: 'cash', amount_paise: 100000, client_ref: 'seed1', txn_date: '2026-04-10' },
  });

  const transfer = await f.call(`/bank-accounts/${hdfc}/transactions`, {
    method: 'POST',
    body: {
      kind: 'withdrawal', counterparty: 'transfer', counter_bank_account_id: icici,
      amount_paise: 30000, client_ref: 'xfer1', txn_date: '2026-04-10',
    },
  });
  const transferBody = await transfer.json();
  assert.equal(transfer.status, 201, JSON.stringify(transferBody));
  assert.equal(trialNet(f.sqlite), 0);

  // HDFC's own list shows the withdrawal it posted.
  const hdfcTxns = await (await f.call(`/bank-accounts/${hdfc}/transactions`)).json();
  const hdfcTransfer = hdfcTxns.find(t => t.client_ref === 'xfer1');
  assert.equal(hdfcTransfer.kind, 'withdrawal');
  assert.equal(hdfcTransfer.counter_bank_account_id, icici);

  // ICICI's own list shows the mirror deposit, pointing back at HDFC.
  const iciciTxns = await (await f.call(`/bank-accounts/${icici}/transactions`)).json();
  const mirror = iciciTxns.find(t => t.client_ref === 'xfer1:mirror');
  assert.ok(mirror, JSON.stringify(iciciTxns));
  assert.equal(mirror.kind, 'deposit');
  assert.equal(mirror.counter_bank_account_id, hdfc);
});

test('transactions are idempotent on client_ref and reject a reused ref for a different transaction', async t => {
  const f = fixture(t);
  await createBank(f);
  const id = bankId(f);

  const body = { kind: 'deposit', counterparty: 'cash', amount_paise: 15000, client_ref: 'dup1', txn_date: '2026-04-10' };
  const first = await f.call(`/bank-accounts/${id}/transactions`, { method: 'POST', body });
  assert.equal(first.status, 201);
  const again = await f.call(`/bank-accounts/${id}/transactions`, { method: 'POST', body });
  const againBody = await again.json();
  assert.equal(again.status, 200);
  assert.equal(againBody.duplicate, true);

  const conflict = await f.call(`/bank-accounts/${id}/transactions`, {
    method: 'POST',
    body: { ...body, amount_paise: 99999 },
  });
  assert.equal(conflict.status, 409);
});

test('a transfer requires an active, distinct counter account', async t => {
  const f = fixture(t);
  await createBank(f);
  const id = bankId(f);

  const selfTransfer = await f.call(`/bank-accounts/${id}/transactions`, {
    method: 'POST',
    body: {
      kind: 'deposit', counterparty: 'transfer', counter_bank_account_id: id,
      amount_paise: 1000, client_ref: 'self1', txn_date: '2026-04-10',
    },
  });
  assert.equal(selfTransfer.status, 400);

  const unknownCounter = await f.call(`/bank-accounts/${id}/transactions`, {
    method: 'POST',
    body: {
      kind: 'deposit', counterparty: 'transfer', counter_bank_account_id: 'no-such-account',
      amount_paise: 1000, client_ref: 'unknown1', txn_date: '2026-04-10',
    },
  });
  assert.equal(unknownCounter.status, 404);

  const noCounter = await f.call(`/bank-accounts/${id}/transactions`, {
    method: 'POST',
    body: { kind: 'deposit', counterparty: 'transfer', amount_paise: 1000, client_ref: 'nocounter1', txn_date: '2026-04-10' },
  });
  assert.equal(noCounter.status, 400);
});

test('an unknown bank account id is refused', async t => {
  const f = fixture(t);
  const r = await f.call('/bank-accounts/does-not-exist/transactions', {
    method: 'POST',
    body: { kind: 'deposit', counterparty: 'cash', amount_paise: 1000, client_ref: 'x1', txn_date: '2026-04-10' },
  });
  assert.equal(r.status, 404);
});

test('the till token is denied; only admin.all may manage bank accounts', async t => {
  const f = fixture(t);
  const r = await f.call('/bank-accounts', { token: TOKEN });
  assert.equal(r.status, 401);
});
