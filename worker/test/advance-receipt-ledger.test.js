/**
 * Advance-receipt voucher lines (Phase 3 Step 3, CA answer Q3).
 *
 *   Dr Bank/Cash              [received]
 *      Cr Advance from Customer [taxable value]
 *      Cr Output CGST/SGST or IGST [tax on the advance]
 *
 * GST is on receipt; the advance is a liability (no revenue). Zero-value tax
 * lines drop out via buildVoucher, so a nil-rate advance is just Dr Cash / Cr
 * Advance. Debits must equal credits.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { advanceReceiptVoucherLines, ACC, UnbalancedVoucher } from '../src/ledger.js';

test('intra-state advance: Dr Bank / Cr Advance / Cr CGST+SGST, balanced', () => {
  // ₹1,180 inclusive @18% = 1000 taxable + 90 + 90.
  const { lines, total } = advanceReceiptVoucherLines({
    receivedPaise: 118000, taxablePaise: 100000,
    cgst: 9000, sgst: 9000, igst: 0, receiptMode: 'bank',
  });
  const by = Object.fromEntries(lines.map(l => [l.account, l]));
  assert.equal(by[ACC.BANK].debit, 118000);
  assert.equal(by[ACC.ADVANCE_FROM_CUSTOMER].credit, 100000);
  assert.equal(by[ACC.OUTPUT_CGST].credit, 9000);
  assert.equal(by[ACC.OUTPUT_SGST].credit, 9000);
  assert.ok(!by[ACC.OUTPUT_IGST], 'no IGST intra-state');
  assert.equal(total, 118000, 'debits = credits = received');
});

test('inter-state advance posts IGST and lands in Bank', () => {
  const { lines } = advanceReceiptVoucherLines({
    receivedPaise: 118000, taxablePaise: 100000,
    cgst: 0, sgst: 0, igst: 18000, receiptMode: 'bank',
  });
  const by = Object.fromEntries(lines.map(l => [l.account, l]));
  assert.equal(by[ACC.OUTPUT_IGST].credit, 18000);
  assert.ok(!by[ACC.OUTPUT_CGST] && !by[ACC.OUTPUT_SGST]);
});

test('cash receipt lands in Cash in Hand', () => {
  const { lines } = advanceReceiptVoucherLines({
    receivedPaise: 50000, taxablePaise: 50000,
    cgst: 0, sgst: 0, igst: 0, receiptMode: 'cash',
  });
  const by = Object.fromEntries(lines.map(l => [l.account, l]));
  assert.equal(by[ACC.CASH].debit, 50000);
  assert.equal(by[ACC.ADVANCE_FROM_CUSTOMER].credit, 50000);
});

test('an unbalanced split (taxable+tax != received) is rejected', () => {
  assert.throws(() => advanceReceiptVoucherLines({
    receivedPaise: 118000, taxablePaise: 100000,
    cgst: 1000, sgst: 1000, igst: 0, receiptMode: 'bank',
  }), UnbalancedVoucher);
});

test('an unknown receipt mode is rejected (advance is real money, cash or bank)', () => {
  assert.throws(() => advanceReceiptVoucherLines({
    receivedPaise: 1000, taxablePaise: 1000, cgst: 0, sgst: 0, igst: 0, receiptMode: 'credit',
  }));
});
