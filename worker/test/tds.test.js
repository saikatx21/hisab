/**
 * TDS section/rate resolution. Pure function, no server, no posting.
 *
 * The client deducts TDS and tests the statutory thresholds; this software only
 * records what was deducted and, where it must show the applicable rate, reads
 * it from the date-effective config seeded in migration 0011 (docs/answer.md Q4).
 * Resolution is date-effective for exactly the reason GST rates are: a document
 * dated before a rate change must use the rate then in force.
 *
 * A section 197 lower/nil-deduction certificate, when valid for the document
 * date, overrides the master rate.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { resolveTds, Invalid } from '../src/services.js';

// Rows shaped like tds_section_master (rate_bps, inclusive effective window).
const SECTIONS = [
  { section_code: '194J_b', payee_type: 'any', rate_bps: 1000, effective_from: '2025-04-01', effective_to: null },
  { section_code: '194C', payee_type: 'individual_huf', rate_bps: 100, effective_from: '2010-07-01', effective_to: null },
  { section_code: '194C', payee_type: 'other', rate_bps: 200, effective_from: '2010-07-01', effective_to: null },
  // A superseded historical window: 194J technical was 10% before 2020.
  { section_code: '194J_a', payee_type: 'any', rate_bps: 1000, effective_from: '2010-07-01', effective_to: '2020-03-31' },
  { section_code: '194J_a', payee_type: 'any', rate_bps: 200, effective_from: '2020-04-01', effective_to: null },
];

const rejects = (fn, why) => assert.throws(fn, Invalid, `should reject: ${why}`);

test('resolves the rate in force on the document date', () => {
  assert.equal(resolveTds(SECTIONS, { section_code: '194J_b', date: '2026-05-01' }).rate_bps, 1000);
  // 194J technical: 10% before Apr 2020, 2% after.
  assert.equal(resolveTds(SECTIONS, { section_code: '194J_a', date: '2019-06-01' }).rate_bps, 1000);
  assert.equal(resolveTds(SECTIONS, { section_code: '194J_a', date: '2026-05-01' }).rate_bps, 200);
});

test('payee type selects the right 194C rate', () => {
  assert.equal(resolveTds(SECTIONS, { section_code: '194C', date: '2026-05-01', payee_type: 'individual_huf' }).rate_bps, 100);
  assert.equal(resolveTds(SECTIONS, { section_code: '194C', date: '2026-05-01', payee_type: 'other' }).rate_bps, 200);
});

test('a payee_type of any matches when the row is any', () => {
  assert.equal(resolveTds(SECTIONS, { section_code: '194J_b', date: '2026-05-01', payee_type: 'individual_huf' }).rate_bps, 1000);
});

test('a date before any window resolves to nothing', () => {
  assert.equal(resolveTds(SECTIONS, { section_code: '194J_b', date: '2020-01-01' }), null);
});

test('an unknown section resolves to nothing', () => {
  assert.equal(resolveTds(SECTIONS, { section_code: '194Z', date: '2026-05-01' }), null);
});

test('a valid section 197 override replaces the master rate', () => {
  const override = {
    section_code: '194J_b', override_rate_bps: 200,
    valid_from: '2026-04-01', valid_to: '2027-03-31',
  };
  const r = resolveTds(SECTIONS, { section_code: '194J_b', date: '2026-05-01' }, override);
  assert.equal(r.rate_bps, 200);
  assert.equal(r.overridden, true);
});

test('an override outside its validity window is ignored', () => {
  const override = {
    section_code: '194J_b', override_rate_bps: 0,
    valid_from: '2025-04-01', valid_to: '2026-03-31',
  };
  const r = resolveTds(SECTIONS, { section_code: '194J_b', date: '2026-05-01' }, override);
  assert.equal(r.rate_bps, 1000, 'expired certificate does not apply');
  assert.equal(r.overridden ?? false, false);
});

test('an override for a different section is ignored', () => {
  const override = {
    section_code: '194C', override_rate_bps: 0,
    valid_from: '2026-04-01', valid_to: '2027-03-31',
  };
  const r = resolveTds(SECTIONS, { section_code: '194J_b', date: '2026-05-01' }, override);
  assert.equal(r.rate_bps, 1000);
});

test('resolution requires a valid document date', () => {
  rejects(() => resolveTds(SECTIONS, { section_code: '194J_b', date: 'today' }), 'bad date');
  rejects(() => resolveTds(SECTIONS, { section_code: '194J_b' }), 'missing date');
});
