/**
 * Party master validation — pure, no database, no posting.
 *
 * These tests pin the shape of a party before anything is written: a
 * customer/supplier with a code, a name, optional contact/credit terms, and an
 * optional opening balance expressed as a non-negative paise amount plus a
 * direction. Money is never float; the direction/amount pair must be
 * internally consistent (none => 0, dr/cr => positive).
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validateParty, Invalid } from '../src/parties.js';

const base = { code: 'ACME', name: 'ACME Corp', party_type: 'customer' };

test('a minimal party normalises with opening-balance defaults', () => {
  const out = validateParty({ ...base });
  assert.equal(out.code, 'ACME');
  assert.equal(out.name, 'ACME Corp');
  assert.equal(out.party_type, 'customer');
  assert.equal(out.opening_balance_paise, 0);
  assert.equal(out.opening_balance_dir, 'none');
  assert.equal(out.opening_balance_as_on, null);
  assert.equal(out.gstin, null);
  assert.equal(out.credit_limit_paise, null);
  assert.equal(out.credit_days, null);
});

test('a full party is accepted and normalised', () => {
  const out = validateParty({
    code: 'SUP-01',
    name: '  Widget Suppliers  ',
    party_type: 'supplier',
    gstin: '27AAAAA0000A1Z5',
    phone: '9876543210',
    email: 'ap@widgets.example',
    billing_address: '12 Industrial Estate',
    state_code: '27',
    credit_limit_paise: 50000000,
    credit_days: 30,
    opening_balance_paise: 118000,
    opening_balance_dir: 'cr',
    opening_balance_as_on: '2026-04-01',
  });
  assert.equal(out.name, 'Widget Suppliers');
  assert.equal(out.party_type, 'supplier');
  assert.equal(out.gstin, '27AAAAA0000A1Z5');
  assert.equal(out.credit_limit_paise, 50000000);
  assert.equal(out.credit_days, 30);
  assert.equal(out.opening_balance_paise, 118000);
  assert.equal(out.opening_balance_dir, 'cr');
  assert.equal(out.opening_balance_as_on, '2026-04-01');
});

test('party_type must be customer or supplier', () => {
  assert.throws(() => validateParty({ ...base, party_type: 'vendor' }), Invalid);
  assert.throws(() => validateParty({ ...base, party_type: '' }), Invalid);
});

test('code and name are required and bounded', () => {
  assert.throws(() => validateParty({ name: 'X', party_type: 'customer' }), Invalid);
  assert.throws(() => validateParty({ code: 'bad code!', name: 'X', party_type: 'customer' }), Invalid);
  assert.throws(() => validateParty({ code: 'ACME', name: '   ', party_type: 'customer' }), Invalid);
  assert.throws(() => validateParty({ code: 'ACME', name: 'x'.repeat(201), party_type: 'customer' }), Invalid);
});

test('opening balance direction and amount must be consistent', () => {
  // none must carry zero
  assert.throws(() => validateParty({ ...base, opening_balance_dir: 'none', opening_balance_paise: 100 }), Invalid);
  // dr/cr must carry a positive amount
  assert.throws(() => validateParty({ ...base, opening_balance_dir: 'dr', opening_balance_paise: 0 }), Invalid);
  assert.throws(() => validateParty({ ...base, opening_balance_dir: 'cr' }), Invalid);
  // a direction that is given with an amount but no explicit zero defaults is fine
  const out = validateParty({ ...base, opening_balance_dir: 'dr', opening_balance_paise: 500, opening_balance_as_on: '2026-04-01' });
  assert.equal(out.opening_balance_dir, 'dr');
  assert.equal(out.opening_balance_paise, 500);
});

test('an opening balance requires an as-on date', () => {
  assert.throws(
    () => validateParty({ ...base, opening_balance_dir: 'dr', opening_balance_paise: 500 }),
    Invalid,
  );
});

test('opening_balance_paise must be a non-negative integer in paise', () => {
  assert.throws(() => validateParty({ ...base, opening_balance_dir: 'dr', opening_balance_paise: 5.5, opening_balance_as_on: '2026-04-01' }), Invalid);
  assert.throws(() => validateParty({ ...base, opening_balance_dir: 'dr', opening_balance_paise: -100, opening_balance_as_on: '2026-04-01' }), Invalid);
});

test('an unknown direction is rejected', () => {
  assert.throws(() => validateParty({ ...base, opening_balance_dir: 'debit', opening_balance_paise: 100, opening_balance_as_on: '2026-04-01' }), Invalid);
});

test('as-on date must be a real ISO calendar date', () => {
  assert.throws(() => validateParty({ ...base, opening_balance_dir: 'dr', opening_balance_paise: 100, opening_balance_as_on: '2026-02-30' }), Invalid);
  assert.throws(() => validateParty({ ...base, opening_balance_dir: 'dr', opening_balance_paise: 100, opening_balance_as_on: 'yesterday' }), Invalid);
});

test('gstin, when present, must look like a GSTIN', () => {
  assert.throws(() => validateParty({ ...base, gstin: 'not-a-gstin' }), Invalid);
  assert.throws(() => validateParty({ ...base, gstin: '27AAAAA0000A1Z' }), Invalid); // too short
  const out = validateParty({ ...base, gstin: '27aaaaa0000a1z5' }); // lower-case normalised
  assert.equal(out.gstin, '27AAAAA0000A1Z5');
});

test('credit terms must be non-negative integers', () => {
  assert.throws(() => validateParty({ ...base, credit_limit_paise: -1 }), Invalid);
  assert.throws(() => validateParty({ ...base, credit_limit_paise: 1.5 }), Invalid);
  assert.throws(() => validateParty({ ...base, credit_days: -5 }), Invalid);
  assert.throws(() => validateParty({ ...base, credit_days: 2.5 }), Invalid);
});

test('a partial (PATCH) validates only supplied fields and rejects empty', () => {
  const out = validateParty({ name: 'Renamed', phone: '12345' }, { partial: true });
  assert.deepEqual(Object.keys(out).sort(), ['name', 'phone']);
  assert.equal(out.name, 'Renamed');
  assert.throws(() => validateParty({}, { partial: true }), Invalid);
});

test('a partial still rejects a bad value', () => {
  assert.throws(() => validateParty({ party_type: 'vendor' }, { partial: true }), Invalid);
  assert.throws(() => validateParty({ gstin: 'nope' }, { partial: true }), Invalid);
});

test('a partial cannot change opening-balance fields (they are immutable once posted)', () => {
  assert.throws(() => validateParty({ opening_balance_paise: 999 }, { partial: true }), Invalid);
  assert.throws(() => validateParty({ opening_balance_dir: 'cr' }, { partial: true }), Invalid);
  assert.throws(() => validateParty({ opening_balance_as_on: '2026-04-01' }, { partial: true }), Invalid);
});

test('is_active is patchable for soft-hide/restore but not settable at creation', () => {
  const out = validateParty({ is_active: 0 }, { partial: true });
  assert.equal(out.is_active, 0);
  assert.throws(() => validateParty({ ...base, is_active: 0 }), Invalid);
});

test('errors name the offending field', () => {
  try {
    validateParty({ ...base, credit_days: -1 });
    assert.fail('expected throw');
  } catch (err) {
    assert.ok(err instanceof Invalid);
    assert.match(err.message, /credit_days/);
  }
});
