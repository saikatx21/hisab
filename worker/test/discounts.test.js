import test from 'node:test';
import assert from 'node:assert/strict';
import { allocateInvoiceDiscount } from '../src/discounts.js';

test('invoice discount uses largest remainder and stable row-order tie break', () => {
  assert.deepEqual(
    allocateInvoiceDiscount([{ taxablePaise: 100 }, { taxablePaise: 100 }, { taxablePaise: 100 }], 2),
    [1, 1, 0],
  );
});

test('invoice discount allocates proportional paise exactly across unlike line values', () => {
  assert.deepEqual(
    allocateInvoiceDiscount([{ taxablePaise: 100 }, { taxablePaise: 300 }], 101),
    [25, 76],
  );
});

test('invoice discount redistributes shares capped by a line discount', () => {
  assert.deepEqual(
    allocateInvoiceDiscount([
      { taxablePaise: 100, lineDiscountPaise: 99 },
      { taxablePaise: 900 },
    ], 100),
    [1, 99],
  );
});

test('invoice discount rejects negative, unsafe and over-value amounts', () => {
  assert.throws(() => allocateInvoiceDiscount([{ taxablePaise: 10 }], -1), TypeError);
  assert.throws(() => allocateInvoiceDiscount([{ taxablePaise: 10 }], 11), RangeError);
  assert.throws(() => allocateInvoiceDiscount([{ taxablePaise: Number.MAX_SAFE_INTEGER + 1 }], 1), TypeError);
});
