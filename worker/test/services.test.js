/**
 * Service master billing basis, rate-card validation, and date-effective rate
 * resolution. Pure functions, no server.
 *
 * The reason resolution is strict about dates: a service invoice dated in June
 * must bill at June's rate even if the rate was raised in August. Picking
 * "today's" rate would silently misprice historical and backdated documents and
 * put a wrong taxable value onto a filed return. This is the same date-effective
 * rule GST rates follow (AGENTS.md 5.1).
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  validateBillingBasis,
  validateRateCard,
  resolveRate,
  BILLING_BASES,
  RATE_UNITS,
  Invalid,
} from '../src/services.js';

const rejects = (fn, why) => assert.throws(fn, Invalid, `should reject: ${why}`);

// --- billing basis ---------------------------------------------------------

test('every real billing basis is accepted', () => {
  for (const b of BILLING_BASES) assert.equal(validateBillingBasis(b), b);
});

test('null billing basis is allowed (good, or unclassified service)', () => {
  assert.equal(validateBillingBasis(null), null);
  assert.equal(validateBillingBasis(undefined), null);
});

test('an unknown billing basis is rejected', () => {
  rejects(() => validateBillingBasis('weekly'), 'not a basis');
  rejects(() => validateBillingBasis('FIXED'), 'case-sensitive');
  rejects(() => validateBillingBasis(''), 'empty string is not null');
  rejects(() => validateBillingBasis(5), 'not a string');
});

// --- rate card validation --------------------------------------------------

const CARD = {
  product_id: 'consulting',
  rate_paise: 500000,
  rate_unit: 'per_hour',
  effective_from: '2026-04-01',
};

test('a complete rate card validates and normalises', () => {
  const out = validateRateCard(CARD);
  assert.equal(out.product_id, 'consulting');
  assert.equal(out.rate_paise, 500000);
  assert.equal(out.rate_unit, 'per_hour');
  assert.equal(out.effective_from, '2026-04-01');
  assert.equal(out.effective_to, null, 'absent end is open-ended null');
  assert.equal(out.client_tier, null, 'absent tier is the default tier');
});

test('every real rate unit is accepted', () => {
  for (const u of RATE_UNITS) {
    assert.equal(validateRateCard({ ...CARD, rate_unit: u }).rate_unit, u);
  }
});

test('rate must be a non-negative integer in paise', () => {
  rejects(() => validateRateCard({ ...CARD, rate_paise: -1 }), 'negative');
  rejects(() => validateRateCard({ ...CARD, rate_paise: 1.5 }), 'float');
  rejects(() => validateRateCard({ ...CARD, rate_paise: '500' }), 'string');
  assert.equal(validateRateCard({ ...CARD, rate_paise: 0 }).rate_paise, 0, 'zero is allowed (free/comp)');
});

test('rate unit must be from the closed set', () => {
  rejects(() => validateRateCard({ ...CARD, rate_unit: 'per_day' }), 'not a unit');
  rejects(() => validateRateCard({ ...CARD, rate_unit: '' }), 'empty');
  rejects(() => validateRateCard({ ...CARD, rate_unit: undefined }), 'missing');
});

test('effective_from is required and must be an ISO calendar date', () => {
  rejects(() => validateRateCard({ ...CARD, effective_from: undefined }), 'missing from');
  rejects(() => validateRateCard({ ...CARD, effective_from: '2026-13-01' }), 'month 13');
  rejects(() => validateRateCard({ ...CARD, effective_from: '2026-04-31' }), 'April has 30 days');
  rejects(() => validateRateCard({ ...CARD, effective_from: '01-04-2026' }), 'wrong order');
  rejects(() => validateRateCard({ ...CARD, effective_from: '2026-4-1' }), 'unpadded');
});

test('effective_to, when present, must be an ISO date not before effective_from', () => {
  assert.equal(
    validateRateCard({ ...CARD, effective_to: '2026-09-30' }).effective_to,
    '2026-09-30',
  );
  rejects(
    () => validateRateCard({ ...CARD, effective_from: '2026-04-01', effective_to: '2026-03-31' }),
    'window ends before it starts',
  );
  // Equal endpoints is a one-day window, allowed.
  assert.equal(
    validateRateCard({ ...CARD, effective_from: '2026-04-01', effective_to: '2026-04-01' }).effective_to,
    '2026-04-01',
  );
});

test('product_id must look like an item id', () => {
  rejects(() => validateRateCard({ ...CARD, product_id: '' }), 'empty');
  rejects(() => validateRateCard({ ...CARD, product_id: 'Has Space' }), 'space/upper');
});

test('a named client tier is kept, blank becomes default (null)', () => {
  assert.equal(validateRateCard({ ...CARD, client_tier: 'wholesale' }).client_tier, 'wholesale');
  assert.equal(validateRateCard({ ...CARD, client_tier: '' }).client_tier, null);
  assert.equal(validateRateCard({ ...CARD, client_tier: '   ' }).client_tier, null);
});

// --- date-effective resolution ---------------------------------------------

// Three windows for one service: an opening rate, a mid-year raise, and an
// open-ended current rate. resolveRate must pick by the document date.
const CARDS = [
  { id: 1, product_id: 'consulting', client_tier: null, rate_paise: 400000, rate_unit: 'per_hour', effective_from: '2026-04-01', effective_to: '2026-06-30', is_active: 1 },
  { id: 2, product_id: 'consulting', client_tier: null, rate_paise: 500000, rate_unit: 'per_hour', effective_from: '2026-07-01', effective_to: null,         is_active: 1 },
  { id: 3, product_id: 'consulting', client_tier: 'wholesale', rate_paise: 350000, rate_unit: 'per_hour', effective_from: '2026-04-01', effective_to: null, is_active: 1 },
];

test('resolves the rate whose window covers the document date', () => {
  assert.equal(resolveRate(CARDS, { product_id: 'consulting', date: '2026-05-15' }).rate_paise, 400000);
  assert.equal(resolveRate(CARDS, { product_id: 'consulting', date: '2026-08-15' }).rate_paise, 500000);
});

test('boundary dates are inclusive on both ends', () => {
  assert.equal(resolveRate(CARDS, { product_id: 'consulting', date: '2026-06-30' }).rate_paise, 400000, 'last day of window 1');
  assert.equal(resolveRate(CARDS, { product_id: 'consulting', date: '2026-07-01' }).rate_paise, 500000, 'first day of window 2');
  assert.equal(resolveRate(CARDS, { product_id: 'consulting', date: '2026-04-01' }).rate_paise, 400000, 'first day of window 1');
});

test('a date before any window resolves to nothing, not the earliest rate', () => {
  assert.equal(resolveRate(CARDS, { product_id: 'consulting', date: '2026-01-01' }), null);
});

test('an open-ended window applies to any date at or after its start', () => {
  assert.equal(resolveRate(CARDS, { product_id: 'consulting', date: '2030-12-31' }).rate_paise, 500000);
});

test('tier selection prefers the named tier, falling back to default', () => {
  // Wholesale has its own rate on this date.
  assert.equal(
    resolveRate(CARDS, { product_id: 'consulting', date: '2026-05-15', client_tier: 'wholesale' }).rate_paise,
    350000,
  );
  // A tier with no card of its own falls back to the default-tier rate.
  assert.equal(
    resolveRate(CARDS, { product_id: 'consulting', date: '2026-05-15', client_tier: 'dealer' }).rate_paise,
    400000,
  );
});

test('inactive cards are ignored by resolution', () => {
  const withInactive = [
    { id: 9, product_id: 'consulting', client_tier: null, rate_paise: 999999, rate_unit: 'per_hour', effective_from: '2026-04-01', effective_to: null, is_active: 0 },
    ...CARDS,
  ];
  assert.notEqual(resolveRate(withInactive, { product_id: 'consulting', date: '2026-05-15' }).rate_paise, 999999);
});

test('an unknown product resolves to nothing', () => {
  assert.equal(resolveRate(CARDS, { product_id: 'nope', date: '2026-05-15' }), null);
});

test('resolution requires a valid document date', () => {
  rejects(() => resolveRate(CARDS, { product_id: 'consulting', date: 'today' }), 'bad date');
  rejects(() => resolveRate(CARDS, { product_id: 'consulting' }), 'missing date');
});
