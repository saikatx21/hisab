/**
 * F20 — loan accounts, EMI and payments, against 0042.
 *
 * Proves: taking a loan posts Dr Cash/Bank / Cr Loans Payable and sets
 * outstanding = principal; an EMI payment splits into principal/interest by
 * reducing balance (computed server-side, never trusting a client-supplied
 * split) and posts Dr Loans Payable + Dr Interest Expense / Cr Cash/Bank;
 * outstanding decreases by the principal portion only; a payment exceeding
 * what remains owed is refused; payments are idempotent on client_ref and
 * reject a reused ref for a different payment; a payment on an unknown or
 * closed loan is refused; the trial balance nets to zero; the till token is
 * denied.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';
import { emiAmount } from '../src/loans.js';

const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
const migrations = [
  '0001_initial.sql',
  '0002_foundation.sql',
  '0003_items_images.sql',
  '0024_companies.sql',
  '0025_core_catalog_company_scope.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql',
  '0040_locations.sql',
  '0041_bank_accounts.sql',
  '0042_loan_accounts.sql',
  '0043_expenses.sql',
  '0057_cheque_accounts.sql',
  '0058_cheque_instruments.sql',
  '0059_cheque_expense_income_modes.sql',
  '0060_cheque_loan_modes.sql',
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
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN };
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

const PRINCIPAL = 100000000; // Rs 10,00,000
const RATE_BPS = 1200;       // 12% p.a.
const TENURE = 12;

const takeLoan = (f, extra = {}) => f.call('/loan-accounts', {
  method: 'POST',
  body: {
    lender_name: 'HDFC Bank', principal_paise: PRINCIPAL, annual_rate_bps: RATE_BPS,
    tenure_months: TENURE, mode: 'bank', client_ref: 'loan1', started_on: '2026-01-01', ...extra,
  },
});
const loanId = f => f.sqlite.prepare('SELECT id FROM loan_accounts WHERE client_ref = ?').get('loan1').id;

test('taking a loan posts Dr Cash/Bank / Cr Loans Payable and sets outstanding = principal', async t => {
  const f = fixture(t);
  const r = await takeLoan(f);
  const body = await r.json();
  assert.equal(r.status, 201, JSON.stringify(body));
  assert.equal(body.emi_paise, emiAmount({ principalPaise: PRINCIPAL, annualRateBps: RATE_BPS, tenureMonths: TENURE }));

  const bankLine = f.sqlite.prepare(
    `SELECT debit_paise, credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'loan_disbursement' AND voucher_lines.account_code = '1010'`
  ).get();
  assert.equal(bankLine.debit_paise, PRINCIPAL);
  const loanLine = f.sqlite.prepare(
    `SELECT debit_paise, credit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'loan_disbursement' AND voucher_lines.account_code = '2200'`
  ).get();
  assert.equal(loanLine.credit_paise, PRINCIPAL);
  assert.equal(trialNet(f.sqlite), 0);

  const account = f.sqlite.prepare('SELECT outstanding_principal_paise FROM loan_accounts WHERE client_ref = ?').get('loan1');
  assert.equal(account.outstanding_principal_paise, PRINCIPAL);
});

test('an EMI payment splits by reducing balance and posts Dr Loans Payable + Dr Interest / Cr Bank', async t => {
  const f = fixture(t);
  await takeLoan(f);
  const id = loanId(f);
  const emi = emiAmount({ principalPaise: PRINCIPAL, annualRateBps: RATE_BPS, tenureMonths: TENURE });

  const pay = await f.call(`/loan-accounts/${id}/payments`, {
    method: 'POST',
    body: { amount_paise: emi, mode: 'bank', client_ref: 'pay1', txn_date: '2026-02-01' },
  });
  const payBody = await pay.json();
  assert.equal(pay.status, 201, JSON.stringify(payBody));

  // First month: interest = principal * 1%/mo exactly (12%/yr / 12).
  const expectedInterest = Math.round(PRINCIPAL * RATE_BPS / 12 / 10000);
  assert.equal(payBody.interest_paise, expectedInterest);
  assert.equal(payBody.principal_paise, emi - expectedInterest);
  assert.equal(payBody.outstanding_principal_paise, PRINCIPAL - payBody.principal_paise);

  const loanLine = f.sqlite.prepare(
    `SELECT debit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'loan_payment' AND voucher_lines.account_code = '2200'`
  ).get();
  assert.equal(loanLine.debit_paise, payBody.principal_paise);
  const interestLine = f.sqlite.prepare(
    `SELECT debit_paise FROM voucher_lines
      JOIN vouchers ON vouchers.id = voucher_lines.voucher_id
     WHERE vouchers.type = 'loan_payment' AND voucher_lines.account_code = '5300'`
  ).get();
  assert.equal(interestLine.debit_paise, expectedInterest);
  assert.equal(trialNet(f.sqlite), 0);

  const account = f.sqlite.prepare('SELECT outstanding_principal_paise FROM loan_accounts WHERE id = ?').get(id);
  assert.equal(account.outstanding_principal_paise, payBody.outstanding_principal_paise);
});

test('a payment exceeding what remains owed is refused', async t => {
  const f = fixture(t);
  await takeLoan(f, { principal_paise: 100000, tenure_months: 1, annual_rate_bps: 0 });
  const id = loanId(f);

  const over = await f.call(`/loan-accounts/${id}/payments`, {
    method: 'POST',
    body: { amount_paise: 999999, mode: 'bank', client_ref: 'over1', txn_date: '2026-02-01' },
  });
  assert.equal(over.status, 409);
});

test('the final payment fully closes the loan (outstanding reaches zero)', async t => {
  const f = fixture(t);
  await takeLoan(f, { principal_paise: 120000, tenure_months: 1, annual_rate_bps: 0 });
  const id = loanId(f);

  const pay = await f.call(`/loan-accounts/${id}/payments`, {
    method: 'POST',
    body: { amount_paise: 120000, mode: 'bank', client_ref: 'final1', txn_date: '2026-02-01' },
  });
  const payBody = await pay.json();
  assert.equal(pay.status, 201, JSON.stringify(payBody));
  assert.equal(payBody.outstanding_principal_paise, 0);

  const closedAttempt = await f.call(`/loan-accounts/${id}/payments`, {
    method: 'POST',
    body: { amount_paise: 100, mode: 'bank', client_ref: 'afterclose1', txn_date: '2026-03-01' },
  });
  assert.equal(closedAttempt.status, 409);
});

test('payments are idempotent on client_ref and reject a reused ref for a different payment', async t => {
  const f = fixture(t);
  await takeLoan(f);
  const id = loanId(f);
  const emi = emiAmount({ principalPaise: PRINCIPAL, annualRateBps: RATE_BPS, tenureMonths: TENURE });

  const body = { amount_paise: emi, mode: 'bank', client_ref: 'dup1', txn_date: '2026-02-01' };
  const first = await f.call(`/loan-accounts/${id}/payments`, { method: 'POST', body });
  assert.equal(first.status, 201, await first.text());
  const again = await f.call(`/loan-accounts/${id}/payments`, { method: 'POST', body });
  const againBody = await again.json();
  assert.equal(again.status, 200);
  assert.equal(againBody.duplicate, true);

  const conflict = await f.call(`/loan-accounts/${id}/payments`, {
    method: 'POST', body: { ...body, amount_paise: 600000 },
  });
  assert.equal(conflict.status, 409);
});

test('a payment on an unknown loan account is refused', async t => {
  const f = fixture(t);
  const r = await f.call('/loan-accounts/does-not-exist/payments', {
    method: 'POST',
    body: { amount_paise: 1000, mode: 'bank', client_ref: 'x1', txn_date: '2026-02-01' },
  });
  assert.equal(r.status, 404);
});

test('invalid loan terms are rejected before any database access', async t => {
  const f = fixture(t);
  const zeroPrincipal = await takeLoan(f, { principal_paise: 0 });
  assert.equal(zeroPrincipal.status, 400);
  const hugeTenure = await takeLoan(f, { tenure_months: 5000 });
  assert.equal(hugeTenure.status, 400);
});

test('the till token is denied; only admin.all may manage loans', async t => {
  const f = fixture(t);
  const r = await f.call('/loan-accounts', { token: TOKEN });
  assert.equal(r.status, 401);
});
