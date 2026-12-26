/**
 * Ledger posting, against a REAL SQLite database rather than a mock.
 *
 * The other unit tests use a hand-written fake `db` because they only exercise
 * arithmetic. These cannot: the defect this file exists to catch lives in how a
 * sub-select resolves against actual rows, which a fake that returns whatever it
 * is told would hide completely.
 *
 * node:sqlite is in the platform, so this still needs no server and no D1.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';

import {
  buildVoucher, voucherStatements, saleVoucherLines, purchaseVoucherLines,
  partyOpeningBalanceVoucherLines, partyReceiptPaymentVoucherLines, chequeClearanceVoucherLines,
  UnbalancedVoucher, ACC, advanceReceiptVoucherLines, loanDisbursementVoucherLines,
  loanPaymentVoucherLines, expenseVoucherLines, otherIncomeVoucherLines,
  fixedAssetPurchaseVoucherLines, vendorPaymentTdsVoucherLines, creditNoteVoucherLines,
  grnAccrualVoucherLines, grnInvoiceApprovalVoucherLines,
} from '../src/ledger.js';

/**
 * Minimal stand-in for the D1 binding that records prepared statements, plus a
 * `batch()` that runs them against real SQLite in one transaction — which is
 * what D1's batch() guarantees, and what the sub-selects rely on.
 */
function realDb() {
  const db = new DatabaseSync(':memory:');

  // The ledger tables exactly as 0002_foundation.sql creates them, including the
  // partial unique index — the partial-ness is central to the bug below.
  db.exec(`
    CREATE TABLE accounts (
      code TEXT PRIMARY KEY, name TEXT NOT NULL, type TEXT NOT NULL, parent_code TEXT
    );
    CREATE TABLE vouchers (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      type TEXT NOT NULL,
      date TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
      narration TEXT NOT NULL DEFAULT '',
      ref TEXT
    );
    CREATE UNIQUE INDEX vouchers_ref_idx ON vouchers (type, ref) WHERE ref IS NOT NULL;
    CREATE TABLE voucher_lines (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      voucher_id INTEGER NOT NULL REFERENCES vouchers(id),
      account_code TEXT NOT NULL REFERENCES accounts(code),
      debit_paise INTEGER NOT NULL DEFAULT 0 CHECK (debit_paise >= 0),
      credit_paise INTEGER NOT NULL DEFAULT 0 CHECK (credit_paise >= 0),
      CHECK ((debit_paise = 0) <> (credit_paise = 0))
    );
  `);

  for (const [code, name, type] of [
    ['1000', 'Cash in Hand', 'asset'], ['1010', 'Bank Account', 'asset'],
    ['1100', 'Sundry Debtors', 'asset'], ['1200', 'Stock in Hand', 'asset'],
    ['1300', 'Input CGST', 'asset'], ['1310', 'Input SGST', 'asset'],
    ['1320', 'Input IGST', 'asset'], ['2000', 'Sundry Creditors', 'liability'],
    ['2100', 'Output CGST', 'liability'], ['2110', 'Output SGST', 'liability'],
    ['2120', 'Output IGST', 'liability'], ['3000', 'Capital Account', 'equity'],
    ['3100', 'Opening Stock Adjustment', 'equity'], ['4000', 'Sales', 'income'],
    ['4100', 'Service Income', 'income'], ['5000', 'Cost of Goods Sold', 'expense'],
    ['5900', 'Round Off', 'expense'], ['3200', 'Opening Balance Equity', 'equity'],
  ]) {
    db.prepare('INSERT INTO accounts (code, name, type) VALUES (?, ?, ?)').run(code, name, type);
  }

  return {
    sqlite: db,
    prepare(sql) {
      return { sql, binds: [], bind(...b) { this.binds = b; return this; } };
    },
    /** Run statements in one transaction, as D1's batch() does. */
    batch(statements) {
      db.exec('BEGIN');
      try {
        for (const s of statements) db.prepare(s.sql).run(...s.binds);
        db.exec('COMMIT');
      } catch (err) {
        db.exec('ROLLBACK');
        throw err;
      }
    },
    query(sql, ...binds) { return db.prepare(sql).all(...binds); },
    get(sql, ...binds) { return db.prepare(sql).get(...binds); },
  };
}

// --- buildVoucher: the balance guarantee --------------------------------------

test('a balanced voucher is accepted and zero lines are dropped', () => {
  const v = buildVoucher([
    { account: ACC.CASH, debit: 5000, credit: 0 },
    { account: ACC.SALES, debit: 0, credit: 5000 },
    { account: ACC.COGS, debit: 0, credit: 0 },     // a services-only bill
  ]);
  assert.equal(v.lines.length, 2, 'the zero line should be dropped');
  assert.equal(v.total, 5000);
});

test('an unbalanced voucher is refused', () => {
  assert.throws(() => buildVoucher([
    { account: ACC.CASH, debit: 5000, credit: 0 },
    { account: ACC.SALES, debit: 0, credit: 4999 },
  ]), UnbalancedVoucher);
});

test('a negative amount is refused, not silently filtered', () => {
  // Two negatives on opposite sides would cancel out and pass a naive balance
  // check while posting an entry for the wrong total.
  assert.throws(() => buildVoucher([
    { account: ACC.CASH, debit: -500, credit: 0 },
    { account: ACC.SALES, debit: 0, credit: -500 },
  ]), UnbalancedVoucher);
});

test('a voucher with no lines at all is refused', () => {
  assert.throws(() => buildVoucher([]), UnbalancedVoucher);
  assert.throws(() => buildVoucher([{ account: ACC.CASH, debit: 0, credit: 0 }]), UnbalancedVoucher);
});

// --- voucherStatements: does each voucher get ITS OWN lines? ------------------

test('a voucher with a ref gets exactly its own lines', () => {
  const db = realDb();

  for (const ref of ['sale-1', 'sale-2']) {
    const v = saleVoucherLines({
      total: 5000, goodsTaxable: 4237, serviceTaxable: 0,
      cgst: 381, sgst: 382, igst: 0, roundOff: 0, cogs: 2000, paymentMode: 'cash',
    });
    db.batch(voucherStatements(db, { type: 'sale', ref, narration: ref }, v.lines));
  }

  const rows = db.query(
    `SELECT v.ref, COUNT(vl.id) n, COALESCE(SUM(vl.debit_paise),0) dr
       FROM vouchers v LEFT JOIN voucher_lines vl ON vl.voucher_id = v.id
      GROUP BY v.id ORDER BY v.id`
  );
  assert.equal(rows.length, 2);
  for (const r of rows) {
    assert.ok(r.n > 0, `voucher ${r.ref} got no lines`);
    assert.equal(r.dr, 5000 + 2000, `voucher ${r.ref} has the wrong debits`);
  }
});

test('TWO NULL-REF VOUCHERS EACH GET THEIR OWN LINES', () => {
  // THE REGRESSION THIS FILE EXISTS FOR.
  //
  // A cash purchase with no supplier invoice number has ref = NULL — the common
  // case for a small shop buying from a local market. Resolving the voucher id
  // with `WHERE type = ? AND ref IS ?` matches the FIRST null-ref voucher of that
  // type, not the one just inserted, so the second purchase's lines are attached
  // to the first purchase's voucher.
  //
  // The partial index `UNIQUE (type, ref) WHERE ref IS NOT NULL` does NOT
  // constrain null refs, so nothing stops two of them existing.
  //
  // What makes this the worst kind of bug: the trial balance still nets to zero,
  // because the lines are all present and balanced — just on the wrong voucher.
  // Every aggregate check passes while the books misattribute money.
  const db = realDb();

  const purchases = [
    { narration: 'Cash purchase A - rice', taxable: 50000, tax: 2500 },
    { narration: 'Cash purchase B - oil', taxable: 30000, tax: 1500 },
  ];

  for (const p of purchases) {
    const v = purchaseVoucherLines({
      taxable: p.taxable,
      cgst: Math.floor(p.tax / 2),
      sgst: p.tax - Math.floor(p.tax / 2),
      igst: 0,
      total: p.taxable + p.tax,
      paymentMode: 'cash',
    });
    db.batch(voucherStatements(
      db, { type: 'purchase', ref: null, narration: p.narration }, v.lines
    ));
  }

  const rows = db.query(
    `SELECT v.id, v.narration, COUNT(vl.id) n, COALESCE(SUM(vl.debit_paise),0) dr
       FROM vouchers v LEFT JOIN voucher_lines vl ON vl.voucher_id = v.id
      GROUP BY v.id ORDER BY v.id`
  );

  assert.equal(rows.length, 2, 'both vouchers should exist');
  for (const r of rows) {
    assert.ok(r.n > 0,
      `voucher ${r.id} ("${r.narration}") got NO lines — they landed on another voucher`);
  }

  // And each must carry its own amount, not the other's as well.
  assert.equal(rows[0].dr, 50000 + 2500, 'purchase A has the wrong debits');
  assert.equal(rows[1].dr, 30000 + 1500, 'purchase B has the wrong debits');
});

test('the trial balance nets to zero even when lines are misattributed', () => {
  // Proof that the balance check cannot catch the bug above, which is why a
  // dedicated test is needed rather than relying on the trial balance.
  const db = realDb();
  for (const n of ['A', 'B']) {
    const v = purchaseVoucherLines({
      taxable: 10000, cgst: 0, sgst: 0, igst: 0, total: 10000, paymentMode: 'cash',
    });
    db.batch(voucherStatements(db, { type: 'purchase', ref: null, narration: n }, v.lines));
  }
  const t = db.get('SELECT SUM(debit_paise) dr, SUM(credit_paise) cr FROM voucher_lines');
  assert.equal(t.dr, t.cr, 'a misattributed ledger still balances — hence this file');
});

test('GRN accrual debits Stock and credits Sundry Creditors at provisional cost', () => {
  const voucher = grnAccrualVoucherLines({ costPaise: 125_500 });
  assert.deepEqual(voucher, {
    lines: [
      { account: ACC.STOCK, debit: 125_500, credit: 0 },
      { account: ACC.CREDITORS, debit: 0, credit: 125_500 },
    ],
    total: 125_500,
  });
});

test('zero-value cost-pending GRN produces no zero-value voucher', () => {
  assert.deepEqual(grnAccrualVoucherLines({ costPaise: 0 }), []);
});

test('GRN accrual rejects unsafe and negative costs before posting', () => {
  assert.throws(() => grnAccrualVoucherLines({ costPaise: -1 }), /non-negative safe integer/);
  assert.throws(() => grnAccrualVoucherLines({ costPaise: Number.MAX_SAFE_INTEGER + 1 }), /non-negative safe integer/);
});

test('GRN invoice approval clears accrual and books variance, COGS, GST and invoice payable', () => {
  const voucher = grnInvoiceApprovalVoucherLines({
    grnAccrualPaise: 10_000,
    inventoryVariancePaise: 400,
    cogsVariancePaise: 600,
    inputCgstPaise: 990,
    inputSgstPaise: 990,
    inputIgstPaise: 0,
    invoicePayablePaise: 12_980,
  });
  assert.deepEqual(voucher, {
    lines: [
      { account: ACC.CREDITORS, debit: 10_000, credit: 0 },
      { account: ACC.STOCK, debit: 400, credit: 0 },
      { account: ACC.COGS, debit: 600, credit: 0 },
      { account: ACC.INPUT_CGST, debit: 990, credit: 0 },
      { account: ACC.INPUT_SGST, debit: 990, credit: 0 },
      { account: ACC.CREDITORS, debit: 0, credit: 12_980 },
    ],
    total: 12_980,
  });
});

test('GRN invoice approval credits the actual settlement account for paid invoices', () => {
  const voucher = grnInvoiceApprovalVoucherLines({
    grnAccrualPaise: 800,
    inventoryVariancePaise: 100,
    cogsVariancePaise: 0,
    inputCgstPaise: 0,
    inputSgstPaise: 0,
    inputIgstPaise: 0,
    invoicePayablePaise: 900,
    paymentMode: 'cash',
  });
  assert.deepEqual(voucher.lines.at(-1), { account: ACC.CASH, debit: 0, credit: 900 });
});

test('a null-ref and a non-null-ref voucher of the same type coexist correctly', () => {
  const db = realDb();

  const a = purchaseVoucherLines({
    taxable: 10000, cgst: 0, sgst: 0, igst: 0, total: 10000, paymentMode: 'cash',
  });
  db.batch(voucherStatements(db, { type: 'purchase', ref: null, narration: 'no invoice' }, a.lines));

  const b = purchaseVoucherLines({
    taxable: 20000, cgst: 0, sgst: 0, igst: 0, total: 20000, paymentMode: 'cash',
  });
  db.batch(voucherStatements(db, { type: 'purchase', ref: 'INV-9', narration: 'with invoice' }, b.lines));

  const rows = db.query(
    `SELECT v.id, COALESCE(SUM(vl.debit_paise),0) dr
       FROM vouchers v LEFT JOIN voucher_lines vl ON vl.voucher_id = v.id
      GROUP BY v.id ORDER BY v.id`
  );
  assert.equal(rows[0].dr, 10000);
  assert.equal(rows[1].dr, 20000);
});

test('many null-ref vouchers each keep their own lines', () => {
  // The bug worsens with volume: with the old resolution every one of these
  // piled onto voucher 1.
  const db = realDb();
  const amounts = [1000, 2000, 3000, 4000, 5000];

  for (const amt of amounts) {
    const v = purchaseVoucherLines({
      taxable: amt, cgst: 0, sgst: 0, igst: 0, total: amt, paymentMode: 'cash',
    });
    db.batch(voucherStatements(db, { type: 'purchase', ref: null, narration: `p${amt}` }, v.lines));
  }

  const rows = db.query(
    `SELECT v.id, COALESCE(SUM(vl.debit_paise),0) dr
       FROM vouchers v LEFT JOIN voucher_lines vl ON vl.voucher_id = v.id
      GROUP BY v.id ORDER BY v.id`
  );
  assert.equal(rows.length, amounts.length);
  rows.forEach((r, i) => {
    assert.equal(r.dr, amounts[i], `voucher ${r.id} should carry only its own ${amounts[i]}`);
  });
});

// --- the standard entries -----------------------------------------------------

test('a sale posts revenue split by goods and services', () => {
  const db = realDb();
  const v = saleVoucherLines({
    total: 9000, goodsTaxable: 4237, serviceTaxable: 3390,
    cgst: 686, sgst: 687, igst: 0, roundOff: 0, cogs: 2000, paymentMode: 'cash',
  });
  db.batch(voucherStatements(db, { type: 'sale', ref: 'mixed-1', narration: 'mixed' }, v.lines));

  const byAccount = {};
  for (const r of db.query(
    `SELECT account_code, SUM(debit_paise) dr, SUM(credit_paise) cr
       FROM voucher_lines GROUP BY account_code`
  )) byAccount[r.account_code] = r;

  assert.equal(byAccount[ACC.SALES].cr, 4237, 'goods revenue to Sales');
  assert.equal(byAccount[ACC.SERVICE_INCOME].cr, 3390, 'service revenue separately');
  assert.equal(byAccount[ACC.COGS].dr, 2000);
  assert.equal(byAccount[ACC.STOCK].cr, 2000);
});

test('a split sale debits each settlement account exactly once', () => {
  const db = realDb();
  const v = saleVoucherLines({
    total: 9000, goodsTaxable: 4237, serviceTaxable: 3390,
    cgst: 686, sgst: 687, igst: 0, roundOff: 0, cogs: 2000,
    settlements: [
      { paymentMode: 'cash', amountPaise: 4000 },
      { paymentMode: 'upi', amountPaise: 5000 },
    ],
  });
  db.batch(voucherStatements(db, { type: 'sale', ref: 'split-1', narration: 'split' }, v.lines));

  const settlementRows = db.query(
    `SELECT account_code, debit_paise
       FROM voucher_lines
      WHERE debit_paise > 0 AND account_code IN (?, ?)
      ORDER BY account_code`,
    ACC.CASH,
    ACC.BANK,
  ).map(row => ({ ...row }));
  assert.deepEqual(settlementRows, [
    { account_code: ACC.CASH, debit_paise: 4000 },
    { account_code: ACC.BANK, debit_paise: 5000 },
  ]);
});

test('cheque receipts post to Cheques in Hand and cheque issues post to Cheques Issued', () => {
  assert.equal(ACC.CHEQUES_IN_HAND, '1020');
  assert.equal(ACC.CHEQUES_ISSUED, '2040');
  const sale = saleVoucherLines({
    total: 5000, goodsTaxable: 5000, serviceTaxable: 0,
    cgst: 0, sgst: 0, igst: 0, roundOff: 0, cogs: 0, paymentMode: 'cheque',
  });
  assert.deepEqual(sale.lines.find(line => line.debit > 0), {
    account: ACC.CHEQUES_IN_HAND, debit: 5000, credit: 0,
  });
  const received = partyReceiptPaymentVoucherLines({ kind: 'receipt', mode: 'cheque', amountPaise: 2500 });
  assert.deepEqual(received.lines[0], { account: ACC.CHEQUES_IN_HAND, debit: 2500, credit: 0 });
  const issued = partyReceiptPaymentVoucherLines({ kind: 'payment', mode: 'cheque', amountPaise: 1800 });
  assert.deepEqual(issued.lines[1], { account: ACC.CHEQUES_ISSUED, debit: 0, credit: 1800 });
  const purchase = purchaseVoucherLines({
    taxable: 1000, cgst: 0, sgst: 0, igst: 0, total: 1000, paymentMode: 'cheque',
  });
  assert.deepEqual(purchase.lines.at(-1), { account: ACC.CHEQUES_ISSUED, debit: 0, credit: 1000 });
});

test('cheque modes use direction-specific control accounts across voucher builders', () => {
  const advance = advanceReceiptVoucherLines({ receivedPaise: 1000, taxablePaise: 1000, cgst: 0, sgst: 0, igst: 0, receiptMode: 'cheque' });
  assert.equal(advance.lines[0].account, ACC.CHEQUES_IN_HAND);
  const loanReceipt = loanDisbursementVoucherLines({ mode: 'cheque', principalPaise: 2000 });
  assert.equal(loanReceipt.lines[0].account, ACC.CHEQUES_IN_HAND);
  const loanIssue = loanPaymentVoucherLines({ mode: 'cheque', principalPaise: 900, interestPaise: 100 });
  assert.equal(loanIssue.lines.at(-1).account, ACC.CHEQUES_ISSUED);
  const expense = expenseVoucherLines({ mode: 'cheque', categoryAccountCode: '5401', amountPaise: 500 });
  assert.equal(expense.lines.at(-1).account, ACC.CHEQUES_ISSUED);
  const otherIncome = otherIncomeVoucherLines({ mode: 'cheque', amountPaise: 500 });
  assert.equal(otherIncome.lines[0].account, ACC.CHEQUES_IN_HAND);
  const asset = fixedAssetPurchaseVoucherLines({ mode: 'cheque', costPaise: 500 });
  assert.equal(asset.lines.at(-1).account, ACC.CHEQUES_ISSUED);
  const vendor = vendorPaymentTdsVoucherLines({ mode: 'cheque', netPaise: 900, tdsPaise: 100, grossPaise: 1000 });
  assert.equal(vendor.lines[1].account, ACC.CHEQUES_ISSUED);
  const refund = creditNoteVoucherLines({ totalPaise: 1000, goodsTaxablePaise: 1000, serviceTaxablePaise: 0, cgstPaise: 0, sgstPaise: 0, igstPaise: 0, roundOffPaise: 0, cogsReversedPaise: 0, stockReturnMode: 'original_lot', taxAdjusted: 1, paymentMode: 'cash', refundMode: 'cheque' });
  assert.equal(refund.lines[0].account, ACC.CHEQUES_ISSUED);
});

test('clearing received and issued cheques moves balances between control accounts', () => {
  const received = chequeClearanceVoucherLines({ direction: 'received', amountPaise: 1200 });
  assert.deepEqual(received.lines, [
    { account: ACC.BANK, debit: 1200, credit: 0 },
    { account: ACC.CHEQUES_IN_HAND, debit: 0, credit: 1200 },
  ]);
  const issued = chequeClearanceVoucherLines({ direction: 'issued', amountPaise: 800 });
  assert.deepEqual(issued.lines, [
    { account: ACC.CHEQUES_ISSUED, debit: 800, credit: 0 },
    { account: ACC.BANK, debit: 0, credit: 800 },
  ]);
});

test('split settlement refuses an unsafe accumulated amount', () => {
  assert.throws(() => saleVoucherLines({
    total: Number.MAX_SAFE_INTEGER,
    goodsTaxable: 0,
    serviceTaxable: 0,
    cgst: 0,
    sgst: 0,
    igst: 0,
    roundOff: 0,
    cogs: 0,
    settlements: [
      { paymentMode: 'cash', amountPaise: Number.MAX_SAFE_INTEGER },
      { paymentMode: 'upi', amountPaise: 2 },
    ],
  }), /settlement total is too large/);
});

test('a credit sale posts to Sundry Debtors, not Cash', () => {
  const db = realDb();
  const v = saleVoucherLines({
    total: 5000, goodsTaxable: 5000, serviceTaxable: 0,
    cgst: 0, sgst: 0, igst: 0, roundOff: 0, cogs: 0, paymentMode: 'credit',
  });
  db.batch(voucherStatements(db, { type: 'sale', ref: 'credit-1', narration: 'unpaid' }, v.lines));

  const debtors = db.get(
    'SELECT SUM(debit_paise) dr FROM voucher_lines WHERE account_code = ?', ACC.DEBTORS);
  assert.equal(debtors.dr, 5000, 'an unpaid sale is a receivable');
});

test('round off posts on the correct side', () => {
  for (const [adj, col] of [[40, 'credit_paise'], [-40, 'debit_paise']]) {
    const db = realDb();
    const v = saleVoucherLines({
      total: 5000 + adj, goodsTaxable: 5000, serviceTaxable: 0,
      cgst: 0, sgst: 0, igst: 0, roundOff: adj, cogs: 0, paymentMode: 'cash',
    });
    db.batch(voucherStatements(db, { type: 'sale', ref: `r${adj}`, narration: 'rounded' }, v.lines));

    const r = db.get(
      `SELECT SUM(${col}) v FROM voucher_lines WHERE account_code = ?`, ACC.ROUND_OFF);
    assert.equal(r.v, Math.abs(adj), `round off ${adj} should be a ${col}`);
  }
});


// --- party opening balance (Phase 6 party master) ----------------------------

test('a customer who owes us debits Debtors and credits Opening Balance Equity', () => {
  const db = realDb();
  const v = partyOpeningBalanceVoucherLines({ partyType: 'customer', dir: 'dr', amountPaise: 118000 });
  db.batch(voucherStatements(db, { type: 'party_opening_balance', ref: 'OB-ACME', narration: 'opening' }, v.lines));

  const debtors = db.get('SELECT SUM(debit_paise) dr FROM voucher_lines WHERE account_code = ?', ACC.DEBTORS);
  const equity = db.get('SELECT SUM(credit_paise) cr FROM voucher_lines WHERE account_code = ?', ACC.OPENING_BALANCE_EQUITY);
  assert.equal(debtors.dr, 118000, 'a customer receivable sits in Sundry Debtors');
  assert.equal(equity.cr, 118000, 'contra is Opening Balance Equity');
});

test('a customer with a credit balance reverses the sides', () => {
  const db = realDb();
  const v = partyOpeningBalanceVoucherLines({ partyType: 'customer', dir: 'cr', amountPaise: 5000 });
  db.batch(voucherStatements(db, { type: 'party_opening_balance', ref: 'OB-ADV', narration: 'advance' }, v.lines));

  const debtors = db.get('SELECT SUM(credit_paise) cr FROM voucher_lines WHERE account_code = ?', ACC.DEBTORS);
  const equity = db.get('SELECT SUM(debit_paise) dr FROM voucher_lines WHERE account_code = ?', ACC.OPENING_BALANCE_EQUITY);
  assert.equal(debtors.cr, 5000, 'a customer advance credits Debtors');
  assert.equal(equity.dr, 5000);
});

test('a supplier we owe credits Creditors and debits Opening Balance Equity', () => {
  const db = realDb();
  const v = partyOpeningBalanceVoucherLines({ partyType: 'supplier', dir: 'cr', amountPaise: 250000 });
  db.batch(voucherStatements(db, { type: 'party_opening_balance', ref: 'OB-SUP', narration: 'payable' }, v.lines));

  const creditors = db.get('SELECT SUM(credit_paise) cr FROM voucher_lines WHERE account_code = ?', ACC.CREDITORS);
  const equity = db.get('SELECT SUM(debit_paise) dr FROM voucher_lines WHERE account_code = ?', ACC.OPENING_BALANCE_EQUITY);
  assert.equal(creditors.cr, 250000, 'a supplier payable sits in Sundry Creditors');
  assert.equal(equity.dr, 250000);
});

test('a supplier with a debit balance (advance paid) reverses the sides', () => {
  const db = realDb();
  const v = partyOpeningBalanceVoucherLines({ partyType: 'supplier', dir: 'dr', amountPaise: 7700 });
  db.batch(voucherStatements(db, { type: 'party_opening_balance', ref: 'OB-SUPADV', narration: 'advance paid' }, v.lines));

  const creditors = db.get('SELECT SUM(debit_paise) dr FROM voucher_lines WHERE account_code = ?', ACC.CREDITORS);
  const equity = db.get('SELECT SUM(credit_paise) cr FROM voucher_lines WHERE account_code = ?', ACC.OPENING_BALANCE_EQUITY);
  assert.equal(creditors.dr, 7700);
  assert.equal(equity.cr, 7700);
});

test('every opening-balance voucher balances (Dr = Cr)', () => {
  for (const [partyType, dir] of [['customer', 'dr'], ['customer', 'cr'], ['supplier', 'dr'], ['supplier', 'cr']]) {
    const v = partyOpeningBalanceVoucherLines({ partyType, dir, amountPaise: 9999 });
    const dr = v.lines.reduce((s, l) => s + l.debit, 0);
    const cr = v.lines.reduce((s, l) => s + l.credit, 0);
    assert.equal(dr, cr, `${partyType}/${dir} must balance`);
    assert.equal(dr, 9999);
  }
});

test('opening-balance builder rejects bad input', () => {
  assert.throws(() => partyOpeningBalanceVoucherLines({ partyType: 'customer', dir: 'dr', amountPaise: 0 }), UnbalancedVoucher);
  assert.throws(() => partyOpeningBalanceVoucherLines({ partyType: 'customer', dir: 'dr', amountPaise: -1 }), UnbalancedVoucher);
  assert.throws(() => partyOpeningBalanceVoucherLines({ partyType: 'customer', dir: 'dr', amountPaise: 1.5 }), UnbalancedVoucher);
  assert.throws(() => partyOpeningBalanceVoucherLines({ partyType: 'customer', dir: 'none', amountPaise: 100 }), UnbalancedVoucher);
  assert.throws(() => partyOpeningBalanceVoucherLines({ partyType: 'employee', dir: 'dr', amountPaise: 100 }), UnbalancedVoucher);
});


// --- party receipts & payments (Phase 6 debit/credit) ------------------------

test('a customer cash receipt debits Cash and credits Debtors', () => {
  const db = realDb();
  const v = partyReceiptPaymentVoucherLines({ kind: 'receipt', mode: 'cash', amountPaise: 50000 });
  db.batch(voucherStatements(db, { type: 'party_receipt', ref: 'PR-1', narration: 'rcpt' }, v.lines));
  assert.equal(db.get('SELECT SUM(debit_paise) d FROM voucher_lines WHERE account_code = ?', ACC.CASH).d, 50000);
  assert.equal(db.get('SELECT SUM(credit_paise) c FROM voucher_lines WHERE account_code = ?', ACC.DEBTORS).c, 50000);
});

test('settlement discounts balance to separate income and expense accounts', () => {
  const receipt = partyReceiptPaymentVoucherLines({
    kind: 'receipt', mode: 'cheque', amountPaise: 10000, discountPaise: 500,
  });
  assert.deepEqual(receipt.lines.map(line => [line.account, line.debit, line.credit]), [
    [ACC.CHEQUES_IN_HAND, 9500, 0],
    [ACC.DISCOUNT_ALLOWED, 500, 0],
    [ACC.DEBTORS, 0, 10000],
  ]);
  const payment = partyReceiptPaymentVoucherLines({
    kind: 'payment', mode: 'bank', amountPaise: 10000, discountPaise: 500,
  });
  assert.deepEqual(payment.lines.map(line => [line.account, line.debit, line.credit]), [
    [ACC.CREDITORS, 10000, 0],
    [ACC.BANK, 0, 9500],
    [ACC.DISCOUNT_RECEIVED, 0, 500],
  ]);
  assert.throws(() => partyReceiptPaymentVoucherLines({
    kind: 'receipt', mode: 'cash', amountPaise: 100, discountPaise: 100,
  }), UnbalancedVoucher);
});

test('unallocated party receipts and payouts use advance asset and liability accounts', () => {
  const receipt = partyReceiptPaymentVoucherLines({
    kind: 'receipt', mode: 'cash', amountPaise: 1000, allocatedPaise: 600,
  });
  assert.deepEqual(receipt.lines.map(line => [line.account, line.debit, line.credit]), [
    [ACC.CASH, 1000, 0],
    [ACC.DEBTORS, 0, 600],
    [ACC.ADVANCE_FROM_CUSTOMER, 0, 400],
  ]);

  const payout = partyReceiptPaymentVoucherLines({
    kind: 'payment', mode: 'bank', amountPaise: 1000, allocatedPaise: 600,
  });
  assert.deepEqual(payout.lines.map(line => [line.account, line.debit, line.credit]), [
    [ACC.CREDITORS, 600, 0],
    [ACC.SUPPLIER_ADVANCES, 400, 0],
    [ACC.BANK, 0, 1000],
  ]);
});

test('a customer bank/upi/card receipt lands in Bank', () => {
  for (const mode of ['bank', 'upi', 'card']) {
    const v = partyReceiptPaymentVoucherLines({ kind: 'receipt', mode, amountPaise: 1200 });
    const bank = v.lines.find(l => l.account === ACC.BANK);
    const debtors = v.lines.find(l => l.account === ACC.DEBTORS);
    assert.equal(bank.debit, 1200, `${mode} debits Bank`);
    assert.equal(debtors.credit, 1200, `${mode} credits Debtors`);
  }
});

test('a supplier payment debits Creditors and credits the settlement account', () => {
  const db = realDb();
  const v = partyReceiptPaymentVoucherLines({ kind: 'payment', mode: 'bank', amountPaise: 90000 });
  db.batch(voucherStatements(db, { type: 'party_payment', ref: 'PP-1', narration: 'pay' }, v.lines));
  assert.equal(db.get('SELECT SUM(debit_paise) d FROM voucher_lines WHERE account_code = ?', ACC.CREDITORS).d, 90000);
  assert.equal(db.get('SELECT SUM(credit_paise) c FROM voucher_lines WHERE account_code = ?', ACC.BANK).c, 90000);
});

test('every party receipt/payment voucher balances (Dr = Cr)', () => {
  for (const kind of ['receipt', 'payment']) {
    for (const mode of ['cash', 'bank', 'upi', 'card']) {
      const v = partyReceiptPaymentVoucherLines({ kind, mode, amountPaise: 7777 });
      const dr = v.lines.reduce((s, l) => s + l.debit, 0);
      const cr = v.lines.reduce((s, l) => s + l.credit, 0);
      assert.equal(dr, cr, `${kind}/${mode} must balance`);
      assert.equal(dr, 7777);
    }
  }
});

test('party receipt/payment builder rejects bad input', () => {
  assert.throws(() => partyReceiptPaymentVoucherLines({ kind: 'receipt', mode: 'cash', amountPaise: 0 }), UnbalancedVoucher);
  assert.throws(() => partyReceiptPaymentVoucherLines({ kind: 'receipt', mode: 'cash', amountPaise: -1 }), UnbalancedVoucher);
  assert.throws(() => partyReceiptPaymentVoucherLines({ kind: 'receipt', mode: 'cash', amountPaise: 1.5 }), UnbalancedVoucher);
  // 'credit' is not a real money movement; it maps to Debtors and is refused.
  assert.throws(() => partyReceiptPaymentVoucherLines({ kind: 'receipt', mode: 'credit', amountPaise: 100 }), UnbalancedVoucher);
  const chequeReceipt = partyReceiptPaymentVoucherLines({ kind: 'receipt', mode: 'cheque', amountPaise: 100 });
  assert.deepEqual(chequeReceipt.lines, [
    { account: ACC.CHEQUES_IN_HAND, debit: 100, credit: 0 },
    { account: ACC.DEBTORS, debit: 0, credit: 100 },
  ]);
  assert.throws(() => partyReceiptPaymentVoucherLines({ kind: 'transfer', mode: 'cash', amountPaise: 100 }), UnbalancedVoucher);
});
