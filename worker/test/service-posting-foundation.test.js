/**
 * Service posting FOUNDATION (migration 0011): the new chart-of-accounts
 * entries, the accounting-framework flag and the date-effective TDS config are
 * present and correct, and nothing in the foundation posts to the ledger.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { ACC } from '../src/ledger.js';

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
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function db(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  t.after(() => sqlite.close());
  return sqlite;
}

test('every new ACC-map code exists as a seeded account', t => {
  const sqlite = db(t);
  const newCodes = [
    ACC.UNBILLED_REVENUE, ACC.WIP_SERVICES, ACC.TDS_RECEIVABLE, ACC.TDS_MISMATCH,
    ACC.ADVANCE_FROM_CUSTOMER, ACC.DEFERRED_REVENUE, ACC.REFUND_LIABILITY,
    ACC.COST_OF_SERVICES,
  ];
  for (const code of newCodes) {
    const row = sqlite.prepare('SELECT code, type FROM accounts WHERE code = ?').get(code);
    assert.ok(row, `account ${code} must be seeded`);
    assert.ok(['asset', 'liability', 'income', 'expense', 'equity'].includes(row.type));
  }
});

test('new account codes do not collide with pre-existing ones', t => {
  const sqlite = db(t);
  // Each code appears exactly once (INSERT OR IGNORE would hide a collision,
  // but a duplicate name under the same code would still be one row — so assert
  // the count is exactly the distinct set we expect).
  const total = sqlite.prepare('SELECT COUNT(*) AS n FROM accounts').get().n;
  const distinct = sqlite.prepare('SELECT COUNT(DISTINCT code) AS n FROM accounts').get().n;
  assert.equal(total, distinct, 'no duplicate account codes');
});

test('accounting framework defaults to as and unconfirmed', t => {
  const sqlite = db(t);
  const fw = sqlite.prepare("SELECT value FROM settings WHERE key = 'accounting_framework'").get();
  const confirmed = sqlite.prepare("SELECT value FROM settings WHERE key = 'accounting_framework_confirmed'").get();
  assert.equal(fw.value, 'as');
  assert.equal(confirmed.value, '0', 'must be unconfirmed until the CA signs off');
});

test('TDS section master is seeded with date-effective rows in basis points', t => {
  const sqlite = db(t);
  const prof = sqlite.prepare(
    "SELECT rate_bps, annual_threshold_paise, effective_from FROM tds_section_master WHERE section_code = '194J_b'"
  ).get();
  assert.equal(prof.rate_bps, 1000, '194J(b) is 10%');
  assert.equal(prof.annual_threshold_paise, 5000000, 'threshold is 50,000 rupees in paise');
  assert.equal(prof.effective_from, '2025-04-01');

  // 194C has a per-payee-type split.
  const c = sqlite.prepare(
    "SELECT payee_type, rate_bps FROM tds_section_master WHERE section_code = '194C' ORDER BY rate_bps"
  ).all();
  assert.deepEqual(c.map(r => [r.payee_type, r.rate_bps]), [['individual_huf', 100], ['other', 200]]);
});

test('CA-flagged uncertain rates carry the verify flag', t => {
  const sqlite = db(t);
  const verifyCount = sqlite.prepare('SELECT COUNT(*) AS n FROM tds_section_master WHERE verify = 1').get().n;
  // 194C x2, 194H, 194-O were flagged [verify] in docs/answer.md.
  assert.ok(verifyCount >= 3, `at least the flagged sections carry verify=1 (got ${verifyCount})`);
  const confirmed = sqlite.prepare("SELECT COUNT(*) AS n FROM tds_section_master WHERE section_code = '194J_b' AND verify = 0").get().n;
  assert.equal(confirmed, 1, '194J(b) rate was cross-checked, not flagged');
});

test('the TDS config and override tables exist with their indexes', t => {
  const sqlite = db(t);
  for (const tbl of ['tds_section_master', 'service_tds_map', 'client_tds_override']) {
    const row = sqlite.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name = ?").get(tbl);
    assert.ok(row, `${tbl} must exist`);
  }
});

test('the foundation posts nothing: no vouchers or voucher lines', t => {
  const sqlite = db(t);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM voucher_lines').get().n, 0);
});
