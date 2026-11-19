/**
 * Service-billing gating foundation (migration 0012, CA final determinations).
 * TDS payment codes seeded and verify flags cleared; engagement types seeded
 * PROPOSED (nothing APPROVED); the DB refuses APPROVED without both signatures;
 * and nothing posts to the ledger.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';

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
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function db(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  t.after(() => sqlite.close());
  return sqlite;
}

test('every TDS section now carries its 2025-Act payment code and is confirmed', t => {
  const sqlite = db(t);
  const expected = {
    '194C|individual_huf': '1023',
    '194C|other': '1024',
    '194H|any': '1006',
    '194O|individual_huf': '1035',
    '194J_a|any': '1026',
    '194J_b|any': '1027',
  };
  for (const [key, code] of Object.entries(expected)) {
    const [section, payee] = key.split('|');
    const row = sqlite.prepare(
      'SELECT payment_code, verify FROM tds_section_master WHERE section_code = ? AND payee_type = ?'
    ).get(section, payee);
    assert.ok(row, `row ${key} exists`);
    assert.equal(row.payment_code, code, `payment code for ${key}`);
    assert.equal(row.verify, 0, `verify cleared for ${key}`);
  }
});

test('194-O stays 0.1% (10 bps), not the pre-Oct-2024 1%', t => {
  const sqlite = db(t);
  const r = sqlite.prepare("SELECT rate_bps FROM tds_section_master WHERE section_code = '194O'").get();
  assert.equal(r.rate_bps, 10);
});

test('no verify-flagged TDS rows remain after the CA confirmation', t => {
  const sqlite = db(t);
  const n = sqlite.prepare('SELECT COUNT(*) AS n FROM tds_section_master WHERE verify = 1').get().n;
  assert.equal(n, 0);
});

test('engagement types are seeded PROPOSED, none APPROVED', t => {
  const sqlite = db(t);
  const total = sqlite.prepare('SELECT COUNT(*) AS n FROM service_engagement_type').get().n;
  const proposed = sqlite.prepare("SELECT COUNT(*) AS n FROM service_engagement_type WHERE status = 'PROPOSED'").get().n;
  const approved = sqlite.prepare("SELECT COUNT(*) AS n FROM service_engagement_type WHERE status = 'APPROVED'").get().n;
  assert.ok(total >= 7, 'the CA starting table is seeded');
  assert.equal(proposed, total, 'all rows PROPOSED');
  assert.equal(approved, 0, 'nothing is APPROVED until signed');
});

test('the DB refuses APPROVED without both signatures', t => {
  const sqlite = db(t);
  const id = sqlite.prepare("SELECT id FROM service_engagement_type WHERE code = 'TM_HOURLY'").get().id;
  // Flipping to APPROVED with no signatures must violate the CHECK.
  assert.throws(
    () => sqlite.prepare("UPDATE service_engagement_type SET status = 'APPROVED' WHERE id = ?").run(id),
    /CHECK|constraint/i,
    'APPROVED without signatures must be rejected by the DB',
  );
  // With both signatures it is allowed.
  sqlite.prepare(
    "UPDATE service_engagement_type SET approved_by_management = 'MD', approved_by_ca = 'CA', approved_on = '2026-10-13', status = 'APPROVED' WHERE id = ?"
  ).run(id);
  const row = sqlite.prepare('SELECT status FROM service_engagement_type WHERE id = ?').get(id);
  assert.equal(row.status, 'APPROVED');
});

test('engagement types carry a tax_method and advance_tax_basis default', t => {
  const sqlite = db(t);
  const row = sqlite.prepare("SELECT tax_method, advance_tax_basis FROM service_engagement_type WHERE code = 'RETAINER_AMC_TIME'").get();
  assert.equal(row.tax_method, 'STRAIGHT_LINE');
  assert.equal(row.advance_tax_basis, 'INCLUSIVE');
});

test('the gating migration posts nothing', t => {
  const sqlite = db(t);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM voucher_lines').get().n, 0);
});
