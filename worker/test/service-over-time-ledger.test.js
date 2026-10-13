/** Pure journal-builder tests for Phase 3 Step 5 over-time billing. */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  serviceOverTimeHourlyAccrualPaise,
  serviceOverTimeAccrualVoucherLines,
  serviceOverTimeMilestoneInvoiceVoucherLines,
  UnbalancedVoucher,
} from '../src/ledger.js';

function assertBalanced(voucher, expectedTotal) {
  const debits = voucher.lines.reduce((sum, line) => sum + line.debit, 0);
  const credits = voucher.lines.reduce((sum, line) => sum + line.credit, 0);
  assert.equal(debits, credits);
  assert.equal(voucher.total, expectedTotal);
}

test('hourly accrual rounds each timesheet with its frozen rate before summing', () => {
  const timesheets = [
    { minutes: 1, rate_paise: 101 },
    { minutes: 59, rate_paise: 101 },
    { minutes: 1, rate_paise: 199 },
  ];

  const accrued = timesheets.map(serviceOverTimeHourlyAccrualPaise);

  assert.deepEqual(accrued, [2, 99, 3]);
  assert.equal(accrued.reduce((sum, amount) => sum + amount, 0), 104);
});

test('over-time accrual has no GST and no invoice settlement', () => {
  const voucher = serviceOverTimeAccrualVoucherLines({
    totalEarnedPaise: 104,
    deferredRevenuePaise: 0,
  });

  assert.deepEqual(voucher.lines, [
    { account: '1110', debit: 104, credit: 0 },
    { account: '4100', debit: 0, credit: 104 },
  ]);
  assertBalanced(voucher, 104);
  assert.ok(voucher.lines.every(line => !line.account.startsWith('21')));
});

test('invoice-first accrual releases deferred revenue before new unbilled revenue', () => {
  const voucher = serviceOverTimeAccrualVoucherLines({
    totalEarnedPaise: 10000,
    deferredRevenuePaise: 4000,
  });

  assert.deepEqual(voucher.lines, [
    { account: '2020', debit: 4000, credit: 0 },
    { account: '1110', debit: 6000, credit: 0 },
    { account: '4100', debit: 0, credit: 10000 },
  ]);
  assertBalanced(voucher, 10000);
});

test('invoice-first accrual releases an exact deferred balance without an asset line', () => {
  const voucher = serviceOverTimeAccrualVoucherLines({
    totalEarnedPaise: 10000,
    deferredRevenuePaise: 10000,
  });

  assert.deepEqual(voucher.lines, [
    { account: '2020', debit: 10000, credit: 0 },
    { account: '4100', debit: 0, credit: 10000 },
  ]);
  assertBalanced(voucher, 10000);
});

test('milestone invoice applies a partial contract asset and defers the balance', () => {
  const voucher = serviceOverTimeMilestoneInvoiceVoucherLines({
    grossPaise: 11801,
    taxablePaise: 10000,
    unbilledRevenuePaise: 6000,
    cgstPaise: 900,
    sgstPaise: 900,
    igstPaise: 0,
    roundOffPaise: 1,
  });

  assert.deepEqual(voucher.lines, [
    { account: '1100', debit: 11801, credit: 0 },
    { account: '1110', debit: 0, credit: 6000 },
    { account: '2020', debit: 0, credit: 4000 },
    { account: '2100', debit: 0, credit: 900 },
    { account: '2110', debit: 0, credit: 900 },
    { account: '5900', debit: 0, credit: 1 },
  ]);
  assert.ok(voucher.lines.every(line => line.account !== '4100'));
  assertBalanced(voucher, 11801);
});

test('milestone invoice with an exact asset has no deferred or service-income line', () => {
  const voucher = serviceOverTimeMilestoneInvoiceVoucherLines({
    grossPaise: 11799,
    taxablePaise: 10000,
    unbilledRevenuePaise: 10000,
    cgstPaise: 900,
    sgstPaise: 900,
    igstPaise: 0,
    roundOffPaise: -1,
  });

  assert.deepEqual(voucher.lines, [
    { account: '1100', debit: 11799, credit: 0 },
    { account: '1110', debit: 0, credit: 10000 },
    { account: '2100', debit: 0, credit: 900 },
    { account: '2110', debit: 0, credit: 900 },
    { account: '5900', debit: 1, credit: 0 },
  ]);
  assert.ok(voucher.lines.every(line => line.account !== '2020' && line.account !== '4100'));
  assertBalanced(voucher, 11800);
});

test('milestone invoice with no asset defers all billed taxable value', () => {
  const voucher = serviceOverTimeMilestoneInvoiceVoucherLines({
    grossPaise: 11800,
    taxablePaise: 10000,
    unbilledRevenuePaise: 0,
    cgstPaise: 900,
    sgstPaise: 900,
    igstPaise: 0,
    roundOffPaise: 0,
  });

  assert.deepEqual(voucher.lines, [
    { account: '1100', debit: 11800, credit: 0 },
    { account: '2020', debit: 0, credit: 10000 },
    { account: '2100', debit: 0, credit: 900 },
    { account: '2110', debit: 0, credit: 900 },
  ]);
  assertBalanced(voucher, 11800);
});

test('over-time ledger builders reject invalid, unsafe and non-positive inputs', () => {
  assert.throws(
    () => serviceOverTimeHourlyAccrualPaise({ minutes: 0, rate_paise: 100 }),
    UnbalancedVoucher,
  );
  assert.throws(
    () => serviceOverTimeHourlyAccrualPaise({ minutes: 1, rate_paise: 0 }),
    UnbalancedVoucher,
  );
  assert.throws(
    () => serviceOverTimeHourlyAccrualPaise({
      minutes: Number.MAX_SAFE_INTEGER,
      rate_paise: 2,
    }),
    UnbalancedVoucher,
  );
  assert.throws(
    () => serviceOverTimeHourlyAccrualPaise({ minutes: 1, rate_paise: Number.MAX_SAFE_INTEGER }),
    UnbalancedVoucher,
  );
  assert.throws(
    () => serviceOverTimeAccrualVoucherLines({ totalEarnedPaise: 0 }),
    UnbalancedVoucher,
  );
  assert.throws(
    () => serviceOverTimeAccrualVoucherLines({ totalEarnedPaise: 100, deferredRevenuePaise: 101 }),
    UnbalancedVoucher,
  );
  assert.throws(
    () => serviceOverTimeMilestoneInvoiceVoucherLines({
      grossPaise: 11800,
      taxablePaise: 10000,
      unbilledRevenuePaise: 10001,
      cgstPaise: 900,
      sgstPaise: 900,
      igstPaise: 0,
      roundOffPaise: 0,
    }),
    UnbalancedVoucher,
  );
  assert.throws(
    () => serviceOverTimeMilestoneInvoiceVoucherLines({
      grossPaise: Number.MAX_SAFE_INTEGER + 1,
      taxablePaise: 1,
      unbilledRevenuePaise: 1,
      cgstPaise: 0,
      sgstPaise: 0,
      igstPaise: 0,
      roundOffPaise: 0,
    }),
    UnbalancedVoucher,
  );
});
