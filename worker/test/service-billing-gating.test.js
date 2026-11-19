/**
 * Service-billing gating and advance-tax helpers. Pure, no server, no posting.
 *
 * These encode two of the CA's final determinations (docs/answer.md):
 *  - the posting engine must REFUSE any engagement type not APPROVED (item 5);
 *  - a GST advance is tax-INCLUSIVE by default, tax back-calculated as
 *    amount × rate / (100 + rate), in integer paise (item 3).
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { engagementPostingAllowed, advanceTaxSplit, Invalid } from '../src/services.js';

// --- posting gate ----------------------------------------------------------

test('posting is allowed only for an APPROVED engagement type', () => {
  assert.equal(engagementPostingAllowed('APPROVED'), true);
  assert.equal(engagementPostingAllowed('PROPOSED'), false);
});

test('any non-APPROVED status refuses posting, including junk', () => {
  for (const s of ['PROPOSED', '', null, undefined, 'approved', 'DRAFT', 'APPROVED ']) {
    assert.equal(engagementPostingAllowed(s), false, `status ${JSON.stringify(s)} must refuse`);
  }
});

// --- advance tax (CA determination 3) --------------------------------------

test('inclusive advance back-calculates tax as amount * rate / (100 + rate)', () => {
  // ₹1,180 inclusive of 18% = ₹1,000 taxable + ₹180 tax. In paise:
  const r = advanceTaxSplit(118000, 1800, 'INCLUSIVE');
  assert.equal(r.taxable_paise, 100000);
  assert.equal(r.tax_paise, 18000);
  assert.equal(r.total_paise, 118000);
});

test('inclusive split always re-sums to the received amount (remainder to tax)', () => {
  // A non-round amount: the parts must still total exactly, no lost paise.
  const r = advanceTaxSplit(100000, 1800, 'INCLUSIVE');
  assert.equal(r.taxable_paise + r.tax_paise, 100000, 'taxable + tax = received');
  assert.ok(r.tax_paise >= 0 && r.taxable_paise >= 0);
});

test('exclusive advance adds tax on top of the amount', () => {
  // EXCLUSIVE: the amount IS the taxable value; tax is added.
  const r = advanceTaxSplit(100000, 1800, 'EXCLUSIVE');
  assert.equal(r.taxable_paise, 100000);
  assert.equal(r.tax_paise, 18000);
  assert.equal(r.total_paise, 118000);
});

test('a zero rate yields zero tax on either basis', () => {
  assert.deepEqual(advanceTaxSplit(50000, 0, 'INCLUSIVE'), { taxable_paise: 50000, tax_paise: 0, total_paise: 50000 });
  assert.deepEqual(advanceTaxSplit(50000, 0, 'EXCLUSIVE'), { taxable_paise: 50000, tax_paise: 0, total_paise: 50000 });
});

test('advance split rejects bad inputs', () => {
  assert.throws(() => advanceTaxSplit(-1, 1800, 'INCLUSIVE'), Invalid, 'negative amount');
  assert.throws(() => advanceTaxSplit(1.5, 1800, 'INCLUSIVE'), Invalid, 'float amount');
  assert.throws(() => advanceTaxSplit(100000, -1, 'INCLUSIVE'), Invalid, 'negative rate');
  assert.throws(() => advanceTaxSplit(100000, 1800, 'SOMETHING'), Invalid, 'bad basis');
});
