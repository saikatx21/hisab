import test from 'node:test';
import assert from 'node:assert/strict';
import { parseQuantityMilli, quantityFromMilli, paiseForQuantity } from '../src/quantity.js';

test('fixed-point quantities parse to milli-units without float arithmetic', () => {
  assert.equal(parseQuantityMilli('0.9'), 900);
  assert.equal(parseQuantityMilli('3.25'), 3250);
  assert.equal(parseQuantityMilli('3.251'), 3251);
  assert.equal(parseQuantityMilli(0), 0);
  assert.equal(quantityFromMilli(900), 0.9);
  assert.equal(quantityFromMilli(3250), 3.25);
});

test('fixed-point quantities reject excess precision, malformed and unsafe values', () => {
  for (const value of ['1.0001', '1e-3', '-0.1', 'NaN', '', '  ']) {
    assert.throws(() => parseQuantityMilli(value), { name: 'InvalidQuantity' });
  }
  assert.throws(() => parseQuantityMilli('9000000000000'), { name: 'InvalidQuantity' });
});

test('quantity times integer-paise unit price rounds once to the nearest paisa', () => {
  assert.equal(paiseForQuantity(1000, 900), 900);
  assert.equal(paiseForQuantity(100, 333), 33);
  assert.equal(paiseForQuantity(101, 500), 51);
});
