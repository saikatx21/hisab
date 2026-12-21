import test from 'node:test';
import assert from 'node:assert/strict';
import { saleQuantityBreakdown } from '../src/sale-quantity.js';

test('promotional free quantity is included in shipped stock quantity', () => {
  assert.deepEqual(saleQuantityBreakdown(2, 1), {
    paidQty: 2,
    freeQty: 1,
    stockQty: 3,
  });
});

test('existing sale quantities remain unchanged when no free quantity is supplied', () => {
  assert.deepEqual(saleQuantityBreakdown(2), {
    paidQty: 2,
    freeQty: 0,
    stockQty: 2,
  });
});

test('free quantity rejects zero paid, negative, fractional, unsafe, and oversized totals', () => {
  for (const [paid, free] of [[0, 1], [1, -1], [1, 0.5], [1, Number.MAX_SAFE_INTEGER], [1_000_000, 1]]) {
    assert.throws(() => saleQuantityBreakdown(paid, free));
  }
});
