/**
 * UPI payment-URI builder — pure, no DB, no posting.
 *
 * The server produces the canonical BHIM/UPI deep link
 * (`upi://pay?pa=...&pn=...&am=...&cu=INR&tn=...`) that a payer app renders as a
 * scannable QR at the counter. The correctness-critical parts are:
 *   - the amount is EXACT rupees.paise derived from integer paise (never float);
 *   - the VPA is shape-valid; and
 *   - every field is URL-encoded, so a payee name with spaces or '&' cannot
 *     corrupt the URI.
 *
 * Generating this URI is NOT a payment. No sale is created or settled here.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { buildUpiUri, validateUpiVpa, Invalid } from '../src/upi.js';

const params = uri => {
  const q = uri.slice(uri.indexOf('?') + 1);
  const out = {};
  for (const pair of q.split('&')) {
    const [k, v] = pair.split('=');
    out[k] = decodeURIComponent(v);
  }
  return out;
};

test('builds a canonical upi://pay URI with the expected fields', () => {
  const uri = buildUpiUri({ vpa: 'merchant@okbank', payeeName: 'ACME Store', amountPaise: 11800 });
  assert.ok(uri.startsWith('upi://pay?'), uri);
  const p = params(uri);
  assert.equal(p.pa, 'merchant@okbank');
  assert.equal(p.pn, 'ACME Store');
  assert.equal(p.am, '118.00');
  assert.equal(p.cu, 'INR');
});

test('amount is exact rupees.paise from integer paise, never a float', () => {
  assert.equal(params(buildUpiUri({ vpa: 'ab@ok', payeeName: 'x', amountPaise: 2510 })).am, '25.10');
  assert.equal(params(buildUpiUri({ vpa: 'ab@ok', payeeName: 'x', amountPaise: 2500 })).am, '25.00');
  assert.equal(params(buildUpiUri({ vpa: 'ab@ok', payeeName: 'x', amountPaise: 1 })).am, '0.01');
  assert.equal(params(buildUpiUri({ vpa: 'ab@ok', payeeName: 'x', amountPaise: 100000000 })).am, '1000000.00');
});

test('a note and a txn ref are included and URL-encoded', () => {
  const uri = buildUpiUri({
    vpa: 'mm@ok', payeeName: 'Food & Co', amountPaise: 5000,
    note: 'Bill #42 (table 3)', txnRef: 'INV/26-27/0001',
  });
  const p = params(uri);
  assert.equal(p.pn, 'Food & Co', 'ampersand in name survives decoding');
  assert.equal(p.tn, 'Bill #42 (table 3)');
  assert.equal(p.tr, 'INV/26-27/0001');
  // the raw URI must not contain a bare & or # inside a value
  const raw = uri.slice(uri.indexOf('?') + 1);
  assert.ok(!raw.includes('Food & Co'), 'name must be percent-encoded in the raw URI');
});

test('a zero or negative amount is rejected', () => {
  assert.throws(() => buildUpiUri({ vpa: 'ab@ok', payeeName: 'x', amountPaise: 0 }), Invalid);
  assert.throws(() => buildUpiUri({ vpa: 'ab@ok', payeeName: 'x', amountPaise: -100 }), Invalid);
});

test('a non-integer paise amount is rejected (no float can leak in)', () => {
  assert.throws(() => buildUpiUri({ vpa: 'ab@ok', payeeName: 'x', amountPaise: 25.5 }), Invalid);
  assert.throws(() => buildUpiUri({ vpa: 'ab@ok', payeeName: 'x', amountPaise: '100' }), Invalid);
});

test('a missing or malformed VPA is rejected', () => {
  assert.throws(() => buildUpiUri({ vpa: '', payeeName: 'x', amountPaise: 100 }), Invalid);
  assert.throws(() => buildUpiUri({ vpa: 'no-handle', payeeName: 'x', amountPaise: 100 }), Invalid);
  assert.throws(() => buildUpiUri({ vpa: '@bank', payeeName: 'x', amountPaise: 100 }), Invalid);
  assert.throws(() => buildUpiUri({ vpa: 'name@', payeeName: 'x', amountPaise: 100 }), Invalid);
});

test('a missing payee name is rejected', () => {
  assert.throws(() => buildUpiUri({ vpa: 'ab@ok', payeeName: '', amountPaise: 100 }), Invalid);
  assert.throws(() => buildUpiUri({ vpa: 'ab@ok', payeeName: '   ', amountPaise: 100 }), Invalid);
});

test('validateUpiVpa accepts real-looking VPAs and normalises case', () => {
  assert.equal(validateUpiVpa('Merchant@OKBank'), 'merchant@okbank');
  assert.equal(validateUpiVpa('  shop.123@ybl '), 'shop.123@ybl');
  assert.equal(validateUpiVpa('a-b_c.d@paytm'), 'a-b_c.d@paytm');
});

test('validateUpiVpa rejects malformed VPAs', () => {
  assert.throws(() => validateUpiVpa('nohandle'), Invalid);
  assert.throws(() => validateUpiVpa('two@parts@here'), Invalid);
  assert.throws(() => validateUpiVpa('@bank'), Invalid);
  assert.throws(() => validateUpiVpa('user@'), Invalid);
  assert.throws(() => validateUpiVpa('user name@bank'), Invalid); // space in handle
  assert.throws(() => validateUpiVpa(123), Invalid);
});
