/** Pure journal builder tests for Phase 3 Step 2 WIP at cost. */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  serviceWipAccrualVoucherLines,
  serviceWipReleaseVoucherLines,
  UnbalancedVoucher,
} from '../src/ledger.js';

test('WIP accrual debits WIP and credits Cost of Services', () => {
  const voucher = serviceWipAccrualVoucherLines({ totalPaise: 12500 });
  assert.deepEqual(voucher.lines, [
    { account: '1210', debit: 12500, credit: 0 },
    { account: '5110', debit: 0, credit: 12500 },
  ]);
  assert.equal(voucher.total, 12500);
});

test('WIP release reverses the exact accrued cost', () => {
  const voucher = serviceWipReleaseVoucherLines({ totalPaise: 12500 });
  assert.deepEqual(voucher.lines, [
    { account: '5110', debit: 12500, credit: 0 },
    { account: '1210', debit: 0, credit: 12500 },
  ]);
});

test('WIP builders reject zero, negative and fractional costs', () => {
  for (const build of [serviceWipAccrualVoucherLines, serviceWipReleaseVoucherLines]) {
    assert.throws(() => build({ totalPaise: 0 }), UnbalancedVoucher);
    assert.throws(() => build({ totalPaise: -1 }), UnbalancedVoucher);
    assert.throws(() => build({ totalPaise: 1.5 }), UnbalancedVoucher);
  }
});
