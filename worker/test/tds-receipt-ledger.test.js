/** Pure journal builder tests for Phase 3 Step 4 TDS receipts. */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { tdsReceiptVoucherLines, UnbalancedVoucher } from '../src/ledger.js';

test('TDS receipt debits bank and TDS receivable against gross debtors', () => {
  const voucher = tdsReceiptVoucherLines({
    receivedPaise: 108000,
    tdsPaise: 10000,
    grossPaise: 118000,
  });
  const by = Object.fromEntries(voucher.lines.map(line => [line.account, line]));
  assert.equal(by['1010'].debit, 108000);
  assert.equal(by['1330'].debit, 10000);
  assert.equal(by['1100'].credit, 118000);
  assert.equal(voucher.total, 118000);
});

test('zero-TDS receipt has no zero-value TDS line', () => {
  const voucher = tdsReceiptVoucherLines({
    receivedPaise: 118000,
    tdsPaise: 0,
    grossPaise: 118000,
  });
  assert.deepEqual(voucher.lines.map(line => line.account), ['1010', '1100']);
});

test('TDS receipt never emits GST or service-income lines', () => {
  const voucher = tdsReceiptVoucherLines({
    receivedPaise: 108000,
    tdsPaise: 10000,
    grossPaise: 118000,
  });
  assert.ok(voucher.lines.every(line => !['2100', '2110', '2120', '4100'].includes(line.account)));
});

test('TDS receipt rejects inconsistent, fractional or non-positive amounts', () => {
  assert.throws(
    () => tdsReceiptVoucherLines({ receivedPaise: 108000, tdsPaise: 10000, grossPaise: 117999 }),
    UnbalancedVoucher,
  );
  assert.throws(
    () => tdsReceiptVoucherLines({ receivedPaise: 108000.5, tdsPaise: 10000, grossPaise: 118000.5 }),
    UnbalancedVoucher,
  );
  assert.throws(
    () => tdsReceiptVoucherLines({ receivedPaise: 0, tdsPaise: 0, grossPaise: 0 }),
    UnbalancedVoucher,
  );
});
