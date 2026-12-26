/**
 * Double-entry posting.
 *
 * One rule, enforced before anything is written: debits equal credits. An
 * unbalanced entry is worse than a rejected request — it silently corrupts
 * every report derived from it, and it is found months later by an accountant
 * rather than immediately by a test. So `buildVoucher` throws instead.
 *
 * Accounts are referenced by code (see the chart of accounts seeded in
 * 0002_foundation.sql), not by name, so renaming "Sundry Debtors" does not
 * break posting logic.
 */

import { divRound } from './gst.js';

export const ACC = {
  CASH: '1000',
  BANK: '1010',
  CHEQUES_IN_HAND: '1020',
  DEBTORS: '1100',
  SUPPLIER_ADVANCES: '1120',
  STOCK: '1200',
  INPUT_CGST: '1300',
  INPUT_SGST: '1310',
  INPUT_IGST: '1320',
  CREDITORS: '2000',
  CHEQUES_ISSUED: '2040',
  OUTPUT_CGST: '2100',
  OUTPUT_SGST: '2110',
  OUTPUT_IGST: '2120',
  SALES: '4000',
  SERVICE_INCOME: '4100',
  COGS: '5000',
  GOODS_WRITTEN_OFF: '5100',
  GST_NOT_RECOVERABLE: '5910',
  ROUND_OFF: '5900',
  // Phase 3 service posting foundation (migration 0011). Seeded, not yet posted:
  // the service-billing slice will use these. See docs/answer.md.
  UNBILLED_REVENUE: '1110',     // Ind AS 115 contract asset (over-time revenue)
  WIP_SERVICES: '1210',         // Ind AS 2 point-in-time service WIP, at cost
  TDS_RECEIVABLE: '1330',       // client-deducted TDS claimed vs income tax
  TDS_MISMATCH: '1340',         // booked but not yet in 26AS/AIS
  ADVANCE_FROM_CUSTOMER: '2010',// advance/retainer received before supply
  DEFERRED_REVENUE: '2020',     // retainer/AMC billed up front, contract liability
  REFUND_LIABILITY: '2030',     // owed back on cancellation/overbilling
  COST_OF_SERVICES: '5110',     // direct cost of services at point-in-time delivery
  // Phase 6 party master (migration 0019). The equity suspense that party
  // opening balances post against; it nets against Capital once all opening
  // balances are entered.
  OPENING_BALANCE_EQUITY: '3200',
  // Vyapar-parity new accounts (migration 0039). See that migration for why
  // each exists; named here so posting functions never spell out a raw code.
  FIXED_ASSETS: '1400',
  ACCUMULATED_DEPRECIATION: '1410', // contra-asset, netted against 1400
  LOANS_PAYABLE: '2200',
  TDS_PAYABLE: '2300',   // TDS Hisab deducts when paying a vendor (mirror of TDS_RECEIVABLE)
  TCS_PAYABLE: '2310',   // TCS Hisab collects from a buyer under s.206C
  OTHER_INCOME: '4200',
  DEPRECIATION_EXPENSE: '5200',
  FIXED_ASSET_DISPOSAL_GAIN: '4210',
  FIXED_ASSET_DISPOSAL_LOSS: '5210',
  DISCOUNT_RECEIVED: '4220',
  DISCOUNT_ALLOWED: '5220',
  INTEREST_EXPENSE: '5300',
  OPERATING_EXPENSES: '5400', // parent for user-named expense categories
};

/** Where the money lands (or is owed from) for a given payment mode. */
/**
 * The payment modes that may be recorded, and the account each settles against.
 *
 * Exported so callers validate against this map rather than keeping their own
 * list that can drift from it. An unrecognised mode used to fall through to
 * Cash in Hand, so a typo ("cheque", "netbanking") silently booked a non-cash
 * sale as cash — the cash balance then never reconciles with the drawer, and
 * nothing in the books shows why.
 */
export const SETTLEMENT_ACCOUNTS = {
  cash: ACC.CASH,
  bank: ACC.BANK,
  card: ACC.BANK,
  upi: ACC.BANK,
  credit: ACC.DEBTORS,   // unpaid: the customer owes us
};

export const PAYMENT_MODES = [...Object.keys(SETTLEMENT_ACCOUNTS), 'cheque'];

/**
 * Where the money lands for a given payment mode.
 *
 * Throws on an unknown mode rather than defaulting. Callers validate first, so
 * reaching this means a bug, and a loud failure beats a quietly wrong ledger.
 */
export const settlementAccount = mode => {
  const account = SETTLEMENT_ACCOUNTS[mode];
  if (!account) throw new Error(`unknown payment mode: ${mode}`);
  return account;
};

const receiptSettlementAccount = mode =>
  mode === 'cheque' ? ACC.CHEQUES_IN_HAND : settlementAccount(mode);
const issueSettlementAccount = mode =>
  mode === 'cheque' ? ACC.CHEQUES_ISSUED : settlementAccount(mode);

export class UnbalancedVoucher extends Error {}

const dr = (account, paise) => ({ account, debit: paise, credit: 0 });
const cr = (account, paise) => ({ account, debit: 0, credit: paise });

function saleSettlementLines(total, paymentMode, settlements) {
  if (settlements === undefined) return [dr(receiptSettlementAccount(paymentMode), total)];
  if (!Array.isArray(settlements) || settlements.length === 0) {
    throw new UnbalancedVoucher('sale must have at least one settlement');
  }

  const seen = new Set();
  let settled = 0;
  const lines = settlements.map(({ paymentMode: mode, amountPaise }) => {
    if (seen.has(mode)) throw new UnbalancedVoucher(`duplicate settlement mode: ${mode}`);
    if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
      throw new UnbalancedVoucher(`invalid settlement amount for ${mode}`);
    }
    if (settled > Number.MAX_SAFE_INTEGER - amountPaise) {
      throw new UnbalancedVoucher('settlement total is too large');
    }
    seen.add(mode);
    settled += amountPaise;
    return dr(mode === 'cheque' ? ACC.CHEQUES_IN_HAND : settlementAccount(mode), amountPaise);
  });

  if (settled !== total) {
    throw new UnbalancedVoucher(`settlements ${settled} != sale total ${total}`);
  }
  return lines;
}

/**
 * Validate and prepare a voucher for writing.
 *
 * Zero-value lines are dropped before balancing: a bill with no goods should
 * not carry a COGS line of 0, and a ledger full of zeroes is harder to read
 * with no information gained.
 *
 * @returns {{lines: Array, total: number}} lines with both sides equal
 * @throws {UnbalancedVoucher}
 */
export function buildVoucher(lines) {
  // Negative amounts are rejected, not filtered. A predicate of `> 0` would
  // silently delete them, and two negatives on opposite sides would cancel out
  // — passing the balance check while posting an entry for the wrong total.
  // This function exists to be the one place a malformed entry is caught, so it
  // has to fail loudly rather than quietly repair.
  const bad = lines.find(l => l.debit < 0 || l.credit < 0);
  if (bad) {
    throw new UnbalancedVoucher(
      `negative amount on ${bad.account}: debit ${bad.debit}, credit ${bad.credit}`
    );
  }

  const kept = lines.filter(l => l.debit !== 0 || l.credit !== 0);

  const debits = kept.reduce((s, l) => s + l.debit, 0);
  const credits = kept.reduce((s, l) => s + l.credit, 0);

  if (debits !== credits) {
    throw new UnbalancedVoucher(
      `debits ${debits} != credits ${credits} (${kept.length} lines)`
    );
  }
  if (kept.length === 0) throw new UnbalancedVoucher('voucher has no lines');

  return { lines: kept, total: debits };
}

/**
 * Journal entry for a sale.
 *
 * Revenue is credited to two different accounts by line kind, which is the
 * main practical reason to model goods and services separately at all: a P&L
 * that lumps them together cannot show which side of the business earns.
 *
 * The COGS/Stock pair is omitted entirely on a services-only bill rather than
 * posted as zeroes.
 *
 *   Dr Cash/Bank/Debtors   total actually payable
 *   Cr Sales               taxable value of goods lines
 *   Cr Service Income      taxable value of service lines
 *   Cr Output CGST/SGST/IGST
 *   Dr/Cr Round Off        the rounding adjustment
 *   Dr COGS                FIFO cost   } goods only
 *   Cr Stock in Hand       FIFO cost   }
 */
export function saleVoucherLines({
  total, goodsTaxable, serviceTaxable, cgst, sgst, igst, roundOff, cogs,
  paymentMode, settlements,
}) {
  return buildVoucher([
    ...saleSettlementLines(total, paymentMode, settlements),
    cr(ACC.SALES, goodsTaxable),
    cr(ACC.SERVICE_INCOME, serviceTaxable),
    cr(ACC.OUTPUT_CGST, cgst),
    cr(ACC.OUTPUT_SGST, sgst),
    cr(ACC.OUTPUT_IGST, igst),
    // Rounding up collects a few paise more than the lines justify, so the
    // difference is income (a credit); rounding down is a cost. One signed
    // number, two possible sides.
    roundOff >= 0 ? cr(ACC.ROUND_OFF, roundOff) : dr(ACC.ROUND_OFF, -roundOff),
    dr(ACC.COGS, cogs),
    cr(ACC.STOCK, cogs),
  ]);
}

/**
 * Journal entry for a purchase.
 *
 * Input GST is debited to an asset, not added to stock value: it is
 * recoverable against output tax, so treating it as inventory cost would
 * overstate both stock and later COGS.
 *
 *   Dr Stock in Hand       taxable value
 *   Dr Input CGST/SGST/IGST
 *   Cr Cash/Bank/Creditors total payable
 */
export function purchaseVoucherLines({ taxable, cgst, sgst, igst, total, paymentMode }) {
  return buildVoucher([
    dr(ACC.STOCK, taxable),
    dr(ACC.INPUT_CGST, cgst),
    dr(ACC.INPUT_SGST, sgst),
    dr(ACC.INPUT_IGST, igst),
    // Credit purchases increase Sundry Creditors; `credit` in the shared
    // settlement map means Sundry Debtors and must not be reused here.
    cr(paymentMode === 'credit' ? ACC.CREDITORS : issueSettlementAccount(paymentMode), total),
  ]);
}

/**
 * Journal for goods received before the supplier's tax invoice.
 *
 *   Dr Stock in Hand       provisional cost excluding GST
 *   Cr Sundry Creditors    GRN accrual until invoice approval
 *
 * A zero-value cost-pending GRN is retained as source/stock state but has no
 * monetary journal; callers must not send an empty list to voucherStatements.
 */
export function grnAccrualVoucherLines({ costPaise }) {
  if (!Number.isSafeInteger(costPaise) || costPaise < 0) {
    throw new UnbalancedVoucher('GRN cost must be a non-negative safe integer in paise');
  }
  if (costPaise === 0) return [];
  return buildVoucher([
    dr(ACC.STOCK, costPaise),
    cr(ACC.CREDITORS, costPaise),
  ]);
}

/**
 * Approve a supplier invoice against a prior GRN. The GRN accrual is cleared,
 * recoverable invoice GST is recognized, and any purchase-price variance is
 * split between the same lot's remaining inventory and COGS. Old sale vouchers
 * are never restated.
 */
export function grnInvoiceApprovalVoucherLines({
  grnAccrualPaise,
  inventoryVariancePaise,
  cogsVariancePaise,
  inputCgstPaise,
  inputSgstPaise,
  inputIgstPaise,
  invoicePayablePaise,
  paymentMode = 'credit',
}) {
  for (const [label, amount] of [
    ['GRN accrual', grnAccrualPaise],
    ['input CGST', inputCgstPaise],
    ['input SGST', inputSgstPaise],
    ['input IGST', inputIgstPaise],
    ['invoice payable', invoicePayablePaise],
  ]) {
    if (!Number.isSafeInteger(amount) || amount < 0) {
      throw new UnbalancedVoucher(`${label} must be a non-negative safe integer in paise`);
    }
  }
  for (const [label, amount] of [
    ['inventory variance', inventoryVariancePaise],
    ['COGS variance', cogsVariancePaise],
  ]) {
    if (!Number.isSafeInteger(amount)) {
      throw new UnbalancedVoucher(`${label} must be a safe integer in paise`);
    }
  }

  const varianceLine = (account, amount) => amount >= 0
    ? dr(account, amount)
    : cr(account, -amount);
  const lines = [
    dr(ACC.CREDITORS, grnAccrualPaise),
    varianceLine(ACC.STOCK, inventoryVariancePaise),
    varianceLine(ACC.COGS, cogsVariancePaise),
    dr(ACC.INPUT_CGST, inputCgstPaise),
    dr(ACC.INPUT_SGST, inputSgstPaise),
    dr(ACC.INPUT_IGST, inputIgstPaise),
    cr(paymentMode === 'credit' ? ACC.CREDITORS : issueSettlementAccount(paymentMode), invoicePayablePaise),
  ];
  if (lines.every(line => line.debit === 0 && line.credit === 0)) return [];
  return buildVoucher(lines);
}

/**
 * Journal entry for a SERVICE ADVANCE RECEIPT (Phase 3 Step 3, CA answer Q3).
 *
 * GST is payable when the advance is received (s.13(2) CGST Act), the advance
 * itself is a liability (not revenue), and the money lands in cash or bank:
 *
 *   Dr Cash/Bank              received
 *      Cr Advance from Customer  taxable value
 *      Cr Output CGST/SGST/IGST  tax on the advance
 *
 * receiptMode is restricted to cash or bank: an advance is real money in, so a
 * 'credit' mode (which would debit Debtors) is meaningless here and rejected.
 * buildVoucher drops zero tax lines, so a nil-rate advance is just Dr Cash / Cr
 * Advance, and it throws unless debits equal credits — i.e. unless
 * taxable + cgst + sgst + igst == received.
 */
export function advanceReceiptVoucherLines({
  receivedPaise, taxablePaise, cgst, sgst, igst, receiptMode,
}) {
  if (receiptMode !== 'cash' && receiptMode !== 'bank' && receiptMode !== 'cheque') {
    throw new Error(`advance receipt mode must be cash or bank, got: ${receiptMode}`);
  }
  return buildVoucher([
    dr(receiptSettlementAccount(receiptMode), receivedPaise),
    cr(ACC.ADVANCE_FROM_CUSTOMER, taxablePaise),
    cr(ACC.OUTPUT_CGST, cgst),
    cr(ACC.OUTPUT_SGST, sgst),
    cr(ACC.OUTPUT_IGST, igst),
  ]);
}

/**
 * Journal entry for a TDS-adjusted service receipt (Phase 3 Step 4).
 *
 * The client remits the net amount and declares the TDS withheld. The full
 * invoice settlement closes Sundry Debtors; TDS is a separate receivable and
 * never reduces output GST or service income:
 *
 *   Dr Bank                 net received
 *   Dr TDS Receivable       client-declared deduction
 *      Cr Sundry Debtors    gross settlement
 *
 * The receipt route deliberately accepts the actual deduction instead of
 * recomputing it from the configured statutory rate. That rate is snapshotted
 * for audit and reconciliation context, while the remittance advice controls
 * the amount posted.
 */
export function tdsReceiptVoucherLines({ receivedPaise, tdsPaise, grossPaise, mode = 'bank' }) {
  if (!Number.isSafeInteger(receivedPaise) || receivedPaise <= 0) {
    throw new UnbalancedVoucher('TDS receipt net amount must be positive');
  }
  if (!Number.isSafeInteger(tdsPaise) || tdsPaise < 0) {
    throw new UnbalancedVoucher('TDS receipt deduction must be a non-negative integer');
  }
  if (!Number.isSafeInteger(grossPaise) || grossPaise <= 0 ||
      receivedPaise > Number.MAX_SAFE_INTEGER - tdsPaise ||
      receivedPaise + tdsPaise !== grossPaise) {
    throw new UnbalancedVoucher('TDS receipt amounts do not reconcile');
  }
  if (mode !== 'bank' && mode !== 'cheque') {
    throw new UnbalancedVoucher('TDS receipt mode must be bank or cheque');
  }
  return buildVoucher([
    dr(receiptSettlementAccount(mode), receivedPaise),
    dr(ACC.TDS_RECEIVABLE, tdsPaise),
    cr(ACC.DEBTORS, grossPaise),
  ]);
}

/**
 * Capitalise explicit point-in-time service cost into WIP. The caller has
 * already applied the CA-approved CTC and overhead policy; this helper only
 * enforces the balanced ledger shape.
 *
 *   Dr Work-in-Progress (Services)  cost
 *      Cr Cost of Services          cost absorbed
 */
export function serviceWipAccrualVoucherLines({ totalPaise }) {
  if (!Number.isSafeInteger(totalPaise) || totalPaise <= 0) {
    throw new UnbalancedVoucher('service WIP cost must be a positive safe integer');
  }
  return buildVoucher([
    dr(ACC.WIP_SERVICES, totalPaise),
    cr(ACC.COST_OF_SERVICES, totalPaise),
  ]);
}

/** Release the exact previously accrued WIP cost at point-in-time recognition. */
export function serviceWipReleaseVoucherLines({ totalPaise }) {
  if (!Number.isSafeInteger(totalPaise) || totalPaise <= 0) {
    throw new UnbalancedVoucher('service WIP release must be a positive safe integer');
  }
  return buildVoucher([
    dr(ACC.COST_OF_SERVICES, totalPaise),
    cr(ACC.WIP_SERVICES, totalPaise),
  ]);
}

/**
 * Value one billable hourly timesheet at its frozen rate.
 *
 * The rate is captured on the timesheet, so a later rate-card change cannot
 * reprice work already performed. Rounding is deliberately per timesheet,
 * rather than after summing minutes: each timesheet is an independent evidence
 * row and the posted accrual must be reproducible from that row alone.
 */
export function serviceOverTimeHourlyAccrualPaise({ minutes, rate_paise } = {}) {
  if (!Number.isSafeInteger(minutes) || minutes <= 0) {
    throw new UnbalancedVoucher('timesheet minutes must be a positive safe integer');
  }
  if (!Number.isSafeInteger(rate_paise) || rate_paise <= 0) {
    throw new UnbalancedVoucher('timesheet rate must be a positive safe integer in paise');
  }
  const product = minutes * rate_paise;
  // divRound adds half the denominator before division. Keep that intermediate
  // integer safe too; a safe product alone is not sufficient at the boundary.
  if (
    minutes > Math.floor(Number.MAX_SAFE_INTEGER / rate_paise) ||
    product > Number.MAX_SAFE_INTEGER - 30
  ) {
    throw new UnbalancedVoucher('timesheet value exceeds the safe integer range');
  }
  return divRound(product, 60);
}

/**
 * Recognise over-time revenue when the invoice was raised first.
 *
 * The deferred amount is the part of the earned value already billed. The
 * remainder is a new contract asset. Both are released against Service Income;
 * GST belongs to the invoice and is intentionally absent here.
 *
 *   Dr Deferred Revenue       already billed and now earned
 *   Dr Unbilled Revenue       earned but not yet billed
 *      Cr Service Income      total earned
 */
export function serviceOverTimeAccrualVoucherLines({
  totalEarnedPaise,
  deferredRevenuePaise = 0,
} = {}) {
  if (!Number.isSafeInteger(totalEarnedPaise) || totalEarnedPaise <= 0) {
    throw new UnbalancedVoucher('earned revenue must be a positive safe integer');
  }
  if (!Number.isSafeInteger(deferredRevenuePaise) || deferredRevenuePaise < 0) {
    throw new UnbalancedVoucher('deferred revenue must be a non-negative safe integer');
  }
  if (deferredRevenuePaise > totalEarnedPaise) {
    throw new UnbalancedVoucher('deferred revenue release cannot exceed earned revenue');
  }

  return buildVoucher([
    dr(ACC.DEFERRED_REVENUE, deferredRevenuePaise),
    dr(ACC.UNBILLED_REVENUE, totalEarnedPaise - deferredRevenuePaise),
    cr(ACC.SERVICE_INCOME, totalEarnedPaise),
  ]);
}

/**
 * Raise an over-time milestone invoice without recognising Service Income.
 *
 * The invoice's taxable value is first applied to the existing contract asset;
 * any remainder is billed ahead of performance and therefore becomes Deferred
 * Revenue. GST is raised on the invoice, and roundOffPaise follows the same
 * signed convention as saleVoucherLines.
 *
 *   Dr Debtors                 gross invoice
 *      Cr Unbilled Revenue     contract asset applied
 *      Cr Deferred Revenue     taxable value billed ahead of earning
 *      Cr Output GST           invoice tax
 *      Cr/Dr Round Off         signed invoice rounding adjustment
 */
export function serviceOverTimeMilestoneInvoiceVoucherLines({
  grossPaise,
  taxablePaise,
  unbilledRevenuePaise,
  cgstPaise = 0,
  sgstPaise = 0,
  igstPaise = 0,
  roundOffPaise = 0,
} = {}) {
  if (!Number.isSafeInteger(grossPaise) || grossPaise <= 0) {
    throw new UnbalancedVoucher('milestone invoice gross must be a positive safe integer');
  }
  if (!Number.isSafeInteger(taxablePaise) || taxablePaise <= 0) {
    throw new UnbalancedVoucher('milestone invoice taxable value must be a positive safe integer');
  }
  if (!Number.isSafeInteger(unbilledRevenuePaise) || unbilledRevenuePaise < 0) {
    throw new UnbalancedVoucher('applied unbilled revenue must be a non-negative safe integer');
  }
  if (unbilledRevenuePaise > taxablePaise) {
    throw new UnbalancedVoucher('applied unbilled revenue cannot exceed taxable value');
  }
  for (const [name, amount] of [
    ['CGST', cgstPaise], ['SGST', sgstPaise], ['IGST', igstPaise],
  ]) {
    if (!Number.isSafeInteger(amount) || amount < 0) {
      throw new UnbalancedVoucher(`${name} must be a non-negative safe integer`);
    }
  }
  if (!Number.isSafeInteger(roundOffPaise)) {
    throw new UnbalancedVoucher('round-off must be a signed safe integer');
  }

  const taxableAndGst = taxablePaise + cgstPaise + sgstPaise + igstPaise;
  if (!Number.isSafeInteger(taxableAndGst)) {
    throw new UnbalancedVoucher('milestone invoice total exceeds the safe integer range');
  }
  const expectedGross = taxableAndGst + roundOffPaise;
  if (!Number.isSafeInteger(expectedGross) || expectedGross !== grossPaise) {
    throw new UnbalancedVoucher('milestone invoice amounts do not reconcile');
  }

  return buildVoucher([
    dr(ACC.DEBTORS, grossPaise),
    cr(ACC.UNBILLED_REVENUE, unbilledRevenuePaise),
    cr(ACC.DEFERRED_REVENUE, taxablePaise - unbilledRevenuePaise),
    cr(ACC.OUTPUT_CGST, cgstPaise),
    cr(ACC.OUTPUT_SGST, sgstPaise),
    cr(ACC.OUTPUT_IGST, igstPaise),
    roundOffPaise >= 0 ? cr(ACC.ROUND_OFF, roundOffPaise) : dr(ACC.ROUND_OFF, -roundOffPaise),
  ]);
}

/**
 * Journal entry for a linked supplier return / debit note.
 *
 * The vendor balance is reduced; no cash or bank account moves until a later
 * supplier settlement is recorded. Input tax is reversed only from the frozen
 * source-purchase components supplied by the debit-note planner.
 *
 *   Dr Sundry Creditors       stock cost + input tax
 *   Cr Stock in Hand          exact FIFO cost removed
 *   Cr Input CGST/SGST/IGST  exact returned tax components
 */
export function purchaseDebitNoteVoucherLines({ stockCost, cgst, sgst, igst, total }) {
  return buildVoucher([
    dr(ACC.CREDITORS, total),
    cr(ACC.STOCK, stockCost),
    cr(ACC.INPUT_CGST, cgst),
    cr(ACC.INPUT_SGST, sgst),
    cr(ACC.INPUT_IGST, igst),
  ]);
}

/**
 * Journal entry for a party's opening balance (Phase 6 party master).
 *
 * An opening balance states what a party already owed us, or we already owed
 * them, on the day the books open. The control account is Sundry Debtors for a
 * customer and Sundry Creditors for a supplier; the contra is the Opening
 * Balance Equity suspense (which nets against Capital once every party's
 * opening balance is entered).
 *
 * The direction is explicit (dr | cr) rather than a signed amount, so a sign
 * error cannot silently turn a receivable into a payable:
 *
 *   customer, dr (owes us):       Dr Sundry Debtors        / Cr Opening Balance Equity
 *   customer, cr (we owe/advance):Dr Opening Balance Equity / Cr Sundry Debtors
 *   supplier, cr (we owe):        Dr Opening Balance Equity / Cr Sundry Creditors
 *   supplier, dr (advance paid):  Dr Sundry Creditors       / Cr Opening Balance Equity
 *
 * @param partyType - 'customer' | 'supplier'
 * @param dir       - 'dr' | 'cr' (the party's balance direction)
 * @param amountPaise - positive integer magnitude
 */
export function partyOpeningBalanceVoucherLines({ partyType, dir, amountPaise }) {
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
    throw new UnbalancedVoucher('opening balance amount must be a positive integer in paise');
  }
  if (dir !== 'dr' && dir !== 'cr') {
    throw new UnbalancedVoucher(`unknown opening balance direction: ${dir}`);
  }
  let control;
  if (partyType === 'customer') control = ACC.DEBTORS;
  else if (partyType === 'supplier') control = ACC.CREDITORS;
  else throw new UnbalancedVoucher(`unknown party type: ${partyType}`);

  const equity = ACC.OPENING_BALANCE_EQUITY;
  // 'dr' means the party's control account carries a debit balance.
  const lines = dir === 'dr'
    ? [dr(control, amountPaise), cr(equity, amountPaise)]
    : [dr(equity, amountPaise), cr(control, amountPaise)];
  return buildVoucher(lines);
}

/**
 * Journal entry for a party receipt or payment (Phase 6 "debit/credit").
 *
 * A receipt is money IN from a customer, settling their receivable; a payment
 * is money OUT to a supplier, settling their payable:
 *
 *   receipt (customer): Dr Cash/Bank      / Cr Sundry Debtors
 *   payment (supplier): Dr Sundry Creditors / Cr Cash/Bank
 *
 * The mode must be a real money-movement account (cash/bank/upi/card → Cash or
 * Bank). 'credit' is refused on purpose: it maps to Debtors, and a receipt or
 * payment is cash actually moving, not another receivable/payable.
 *
 * @param kind        'receipt' | 'payment'
 * @param mode        'cash' | 'bank' | 'upi' | 'card'
 * @param amountPaise positive integer magnitude
 */
const PARTY_SETTLEMENT_MODES = new Set(['cash', 'bank', 'upi', 'card', 'cheque']);

export function partyReceiptPaymentVoucherLines({
  kind, mode, settlements, amountPaise, discountPaise = 0, allocatedPaise = amountPaise,
}) {
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
    throw new UnbalancedVoucher('receipt/payment amount must be a positive integer in paise');
  }
  if (!Number.isSafeInteger(discountPaise) || discountPaise < 0 || discountPaise >= amountPaise) {
    throw new UnbalancedVoucher('settlement discount must be a non-negative integer smaller than the amount');
  }
  if (!Number.isSafeInteger(allocatedPaise) || allocatedPaise < 0 || allocatedPaise > amountPaise) {
    throw new UnbalancedVoucher('allocated amount must be an integer from zero to the amount');
  }
  let settlementRows;
  if (settlements !== undefined) {
    if (!Array.isArray(settlements) || settlements.length < 2 || settlements.length > PARTY_SETTLEMENT_MODES.size) {
      throw new UnbalancedVoucher('split settlement must contain 2 to 5 payment modes');
    }
    const seen = new Set();
    let settledPaise = 0;
    settlementRows = settlements.map(({ mode: settlementMode, amountPaise: settlementAmount }) => {
      if (!PARTY_SETTLEMENT_MODES.has(settlementMode) || seen.has(settlementMode)) {
        throw new UnbalancedVoucher(`invalid or duplicate split settlement mode: ${settlementMode}`);
      }
      if (!Number.isSafeInteger(settlementAmount) || settlementAmount <= 0 ||
          !Number.isSafeInteger(settledPaise + settlementAmount)) {
        throw new UnbalancedVoucher(`invalid split settlement amount for ${settlementMode}`);
      }
      seen.add(settlementMode);
      settledPaise += settlementAmount;
      return { mode: settlementMode, amountPaise: settlementAmount };
    });
    if (settledPaise !== amountPaise - discountPaise) {
      throw new UnbalancedVoucher('split settlements must equal the amount received after discount');
    }
  } else {
    if (!PARTY_SETTLEMENT_MODES.has(mode)) {
      throw new UnbalancedVoucher(`unsupported party settlement mode: ${mode}`);
    }
    settlementRows = [{ mode, amountPaise: amountPaise - discountPaise }];
  }
  const onAccountPaise = amountPaise - allocatedPaise;
  if (kind === 'receipt') {
    return buildVoucher([
      ...settlementRows.map(row => dr(receiptSettlementAccount(row.mode), row.amountPaise)),
      ...(discountPaise ? [dr(ACC.DISCOUNT_ALLOWED, discountPaise)] : []),
      ...(allocatedPaise ? [cr(ACC.DEBTORS, allocatedPaise)] : []),
      ...(onAccountPaise ? [cr(ACC.ADVANCE_FROM_CUSTOMER, onAccountPaise)] : []),
    ]);
  }
  if (kind === 'payment') {
    return buildVoucher([
      ...(allocatedPaise ? [dr(ACC.CREDITORS, allocatedPaise)] : []),
      ...(onAccountPaise ? [dr(ACC.SUPPLIER_ADVANCES, onAccountPaise)] : []),
      ...settlementRows.map(row => cr(issueSettlementAccount(row.mode), row.amountPaise)),
      ...(discountPaise ? [cr(ACC.DISCOUNT_RECEIVED, discountPaise)] : []),
    ]);
  }
  throw new UnbalancedVoucher(`unknown party transaction kind: ${kind}`);
}

/**
 * Move an existing receivable/payable between two parties without moving cash.
 * Customer balances are debit-normal; supplier balances are credit-normal.
 * Both sides remain on the corresponding party control account so the party
 * sub-ledger and general ledger stay aligned.
 */
export function partyTransferVoucherLines({ partyType, amountPaise }) {
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
    throw new UnbalancedVoucher('party transfer amount must be a positive integer in paise');
  }
  if (partyType === 'customer') {
    return buildVoucher([dr(ACC.DEBTORS, amountPaise), cr(ACC.DEBTORS, amountPaise)]);
  }
  if (partyType === 'supplier') {
    return buildVoucher([dr(ACC.CREDITORS, amountPaise), cr(ACC.CREDITORS, amountPaise)]);
  }
  throw new UnbalancedVoucher('party transfer requires two customer parties or two supplier parties');
}

/** Move a pending cheque to/from the bank on its recorded clearance date. */
export function chequeClearanceVoucherLines({ direction, amountPaise }) {
  if (direction !== 'received' && direction !== 'issued') {
    throw new UnbalancedVoucher('unknown cheque direction: ' + direction);
  }
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
    throw new UnbalancedVoucher('cheque clearance amount must be a positive integer in paise');
  }
  return buildVoucher(direction === 'received'
    ? [dr(ACC.BANK, amountPaise), cr(ACC.CHEQUES_IN_HAND, amountPaise)]
    : [dr(ACC.CHEQUES_ISSUED, amountPaise), cr(ACC.BANK, amountPaise)]
  );
}

/**
 * Journal entry for a bank account deposit/withdrawal (F18).
 *
 * A bank account is a sub-ledger of the single control account 1010; moving
 * money into or out of it never touches a different top-level account per
 * bank, so adding a tenth bank account changes nothing here.
 *
 *   deposit,  counterparty cash:     Dr Bank / Cr Cash
 *   withdrawal, counterparty cash:   Dr Cash / Cr Bank
 *   deposit,  counterparty transfer: Dr Bank (this account) / Cr Bank (source)
 *   withdrawal, counterparty transfer: Dr Bank (destination) / Cr Bank (this account)
 *
 * A transfer between two of a company's own bank accounts both debits and
 * credits account 1010 — the control-account total is unchanged, exactly as
 * a real transfer between two of a company's own accounts should read: no
 * money entered or left the business, it only moved shelf.
 *
 * @param kind         'deposit' | 'withdrawal'
 * @param counterparty 'cash' | 'transfer'
 * @param amountPaise  positive integer magnitude
 */
export function bankTransactionVoucherLines({ kind, counterparty, amountPaise }) {
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
    throw new UnbalancedVoucher('bank transaction amount must be a positive integer in paise');
  }
  if (kind !== 'deposit' && kind !== 'withdrawal') {
    throw new UnbalancedVoucher(`unknown bank transaction kind: ${kind}`);
  }
  // A transfer is Bank-to-Bank on both sides; buildVoucher's balance check is
  // what actually enforces this is a real movement, not special-cased here.
  const other = counterparty === 'cash' ? ACC.CASH : ACC.BANK;
  if (kind === 'deposit') {
    return buildVoucher([dr(ACC.BANK, amountPaise), cr(other, amountPaise)]);
  }
  return buildVoucher([dr(other, amountPaise), cr(ACC.BANK, amountPaise)]);
}

/**
 * Journal entry for taking a loan (F20): the lender pays the business, which
 * owes it back.
 *
 *   Dr Cash/Bank / Cr Loans Payable
 *
 * mode here is the account the disbursement landed in — only cash/bank, same
 * as every other direct money-movement voucher (never 'credit' — a loan
 * taken is not itself a receivable/payable on top of another one).
 */
export function loanDisbursementVoucherLines({ mode, principalPaise }) {
  if (!Number.isSafeInteger(principalPaise) || principalPaise <= 0) {
    throw new UnbalancedVoucher('loan principal must be a positive integer in paise');
  }
  const settlement = receiptSettlementAccount(mode);
  return buildVoucher([dr(settlement, principalPaise), cr(ACC.LOANS_PAYABLE, principalPaise)]);
}

/**
 * Journal entry for one EMI payment (F20): reducing-balance interest means
 * each payment splits into a principal portion (reduces what is owed) and an
 * interest portion (a real, period-specific expense) — these are computed by
 * emiSchedule() in loans.js, not here; this function only posts the already-
 * split amounts.
 *
 *   Dr Loans Payable (principal portion)
 *   Dr Interest Expense (interest portion)
 *   Cr Cash/Bank (principal + interest)
 *
 * A pure principal-only prepayment (interestPaise = 0) still balances: the
 * second debit line is simply absent (buildVoucher drops zero-value lines).
 */
export function loanPaymentVoucherLines({ mode, principalPaise, interestPaise }) {
  if (!Number.isSafeInteger(principalPaise) || principalPaise < 0) {
    throw new UnbalancedVoucher('loan payment principal portion must be a non-negative integer in paise');
  }
  if (!Number.isSafeInteger(interestPaise) || interestPaise < 0) {
    throw new UnbalancedVoucher('loan payment interest portion must be a non-negative integer in paise');
  }
  if (principalPaise + interestPaise <= 0) {
    throw new UnbalancedVoucher('loan payment must move a positive amount');
  }
  const settlement = issueSettlementAccount(mode);
  return buildVoucher([
    dr(ACC.LOANS_PAYABLE, principalPaise),
    dr(ACC.INTEREST_EXPENSE, interestPaise),
    cr(settlement, principalPaise + interestPaise),
  ]);
}

/**
 * Journal entry for an expense payment (F17): money paid out for a
 * user-named expense category.
 *
 *   Dr <category account>  (a child of Operating Expenses)
 *   Cr Cash/Bank
 *
 * categoryAccountCode is the account the category was created against
 * (accounts.code), not validated here for existence — the route already
 * confirms the category row exists before calling this, and accounts has no
 * company_id for this function to re-check against.
 */
export function expenseVoucherLines({ mode, categoryAccountCode, amountPaise }) {
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
    throw new UnbalancedVoucher('expense amount must be a positive integer in paise');
  }
  const settlement = issueSettlementAccount(mode);
  return buildVoucher([dr(categoryAccountCode, amountPaise), cr(settlement, amountPaise)]);
}

/**
 * Journal entry for other income (F17): money received that is not a sale —
 * mirrors expenseVoucherLines with sides swapped and a single shared account
 * (4200 Other Income) rather than a per-category account, since this slice
 * has no user-named income categories (see 0043's design note).
 *
 *   Dr Cash/Bank
 *   Cr Other Income
 */
export function otherIncomeVoucherLines({ mode, amountPaise }) {
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
    throw new UnbalancedVoucher('other income amount must be a positive integer in paise');
  }
  const settlement = receiptSettlementAccount(mode);
  return buildVoucher([dr(settlement, amountPaise), cr(ACC.OTHER_INCOME, amountPaise)]);
}

/**
 * Journal entry for buying a fixed asset (F21).
 *
 *   Dr Fixed Assets / Cr Cash/Bank
 *
 * Mirrors loanDisbursementVoucherLines exactly — buying an asset for cash is
 * the same shape as taking a loan, just with a different debit account.
 */
export function fixedAssetPurchaseVoucherLines({ mode, costPaise }) {
  if (!Number.isSafeInteger(costPaise) || costPaise <= 0) {
    throw new UnbalancedVoucher('fixed asset cost must be a positive integer in paise');
  }
  const settlement = issueSettlementAccount(mode);
  return buildVoucher([dr(ACC.FIXED_ASSETS, costPaise), cr(settlement, costPaise)]);
}

/**
 * Journal entry for one depreciation run (F21), straight-line:
 *
 *   Dr Depreciation Expense / Cr Accumulated Depreciation
 *
 * No cash moves — this never touches Cash/Bank, unlike every other voucher
 * function in this file. amountPaise is computed by the route from
 * depreciable_paise / useful_life_years (months in the period / 12), never
 * here — this function only posts an already-computed figure.
 */
export function fixedAssetDepreciationVoucherLines({ amountPaise }) {
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
    throw new UnbalancedVoucher('depreciation amount must be a positive integer in paise');
  }
  return buildVoucher([dr(ACC.DEPRECIATION_EXPENSE, amountPaise), cr(ACC.ACCUMULATED_DEPRECIATION, amountPaise)]);
}

/** Derecognise a fixed asset and post its disposal gain/loss through the ledger. */
export function fixedAssetDisposalVoucherLines({
  mode, proceedsPaise, costPaise, accumulatedDepreciationPaise,
  saleCgstPaise = 0, saleSgstPaise = 0, saleIgstPaise = 0,
  additionalCgstPaise = 0, additionalSgstPaise = 0, additionalIgstPaise = 0,
}) {
  const amounts = [proceedsPaise, costPaise, accumulatedDepreciationPaise,
    saleCgstPaise, saleSgstPaise, saleIgstPaise,
    additionalCgstPaise, additionalSgstPaise, additionalIgstPaise];
  if (amounts.some(value => !Number.isSafeInteger(value) || value < 0) ||
      proceedsPaise <= 0 || costPaise <= 0 || accumulatedDepreciationPaise > costPaise) {
    throw new UnbalancedVoucher('fixed-asset disposal amounts must be non-negative safe integer paise');
  }
  if (!['cash', 'bank', 'upi', 'card', 'cheque', 'credit'].includes(mode)) {
    throw new UnbalancedVoucher(`unsupported fixed-asset disposal mode: ${mode}`);
  }
  const invoiceTax = saleCgstPaise + saleSgstPaise + saleIgstPaise;
  const additionalTax = additionalCgstPaise + additionalSgstPaise + additionalIgstPaise;
  const grossReceivable = proceedsPaise + invoiceTax;
  const carryingValue = costPaise - accumulatedDepreciationPaise;
  const gainPaise = Math.max(0, proceedsPaise - carryingValue);
  const lossPaise = Math.max(0, carryingValue - proceedsPaise);
  if (![invoiceTax, additionalTax, grossReceivable, carryingValue, gainPaise, lossPaise]
    .every(Number.isSafeInteger)) {
    throw new UnbalancedVoucher('fixed-asset disposal total exceeds safe integer paise');
  }
  const settlement = mode === 'credit' ? ACC.DEBTORS : receiptSettlementAccount(mode);
  const lines = [dr(settlement, grossReceivable)];
  if (accumulatedDepreciationPaise > 0) lines.push(dr(ACC.ACCUMULATED_DEPRECIATION, accumulatedDepreciationPaise));
  lines.push(cr(ACC.FIXED_ASSETS, costPaise));
  if (saleCgstPaise + additionalCgstPaise > 0) lines.push(cr(ACC.OUTPUT_CGST, saleCgstPaise + additionalCgstPaise));
  if (saleSgstPaise + additionalSgstPaise > 0) lines.push(cr(ACC.OUTPUT_SGST, saleSgstPaise + additionalSgstPaise));
  if (saleIgstPaise + additionalIgstPaise > 0) lines.push(cr(ACC.OUTPUT_IGST, saleIgstPaise + additionalIgstPaise));
  if (additionalTax > 0) lines.push(dr(ACC.GST_NOT_RECOVERABLE, additionalTax));
  if (gainPaise > 0) lines.push(cr(ACC.FIXED_ASSET_DISPOSAL_GAIN, gainPaise));
  if (lossPaise > 0) lines.push(dr(ACC.FIXED_ASSET_DISPOSAL_LOSS, lossPaise));
  return buildVoucher(lines);
}

/**
 * Journal entry for a supplier payment where Hisab deducts TDS before
 * remitting (F26) — the mirror of tdsReceiptVoucherLines, with sides
 * swapped: there, a client's deduction reduces what Hisab RECEIVES; here,
 * Hisab's own deduction reduces what the VENDOR receives, and the withheld
 * amount becomes something Hisab owes the government, not an asset Hisab
 * can claim.
 *
 *   Dr Sundry Creditors    gross amount settled (extinguishes the full payable)
 *      Cr Cash/Bank        net amount actually paid to the vendor
 *      Cr TDS Payable      amount withheld, owed to the government
 *
 * Same "accept the actual figure, don't recompute" stance as the receipt
 * side: tdsPaise is resolveTds()'s output already applied by the caller,
 * not re-derived here.
 */
export function vendorPaymentTdsVoucherLines({ mode, netPaise, tdsPaise, grossPaise }) {
  if (!Number.isSafeInteger(netPaise) || netPaise <= 0) {
    throw new UnbalancedVoucher('vendor payment net amount must be positive');
  }
  if (!Number.isSafeInteger(tdsPaise) || tdsPaise < 0) {
    throw new UnbalancedVoucher('vendor TDS deduction must be a non-negative integer');
  }
  if (!Number.isSafeInteger(grossPaise) || grossPaise <= 0 || netPaise + tdsPaise !== grossPaise) {
    throw new UnbalancedVoucher('vendor payment amounts do not reconcile');
  }
  const settlement = issueSettlementAccount(mode);
  return buildVoucher([
    dr(ACC.CREDITORS, grossPaise),
    cr(settlement, netPaise),
    cr(ACC.TDS_PAYABLE, tdsPaise),
  ]);
}

/**
 * Journal entry for a credit sale where Hisab collects TCS from the buyer
 * (F26, s.206C) — the mirror of Output GST: tax collected on the
 * government's behalf is a liability, never income, same reasoning the
 * existing GST accounts already apply.
 *
 *   Dr Sundry Debtors   gross amount owed by the buyer (sale value + TCS)
 *      Cr Sales          the sale itself (unchanged by TCS)
 *      Cr TCS Payable    amount collected, owed to the government
 *
 * Posted alongside the normal sale voucher, not instead of it — this
 * function only adds the TCS line; the caller still posts saleVoucherLines
 * for the sale itself. Kept separate because TCS applies to only the
 * narrow subset of credit sales that cross a buyer's annual threshold
 * (see 0047), not every sale this POS records.
 */
export function salesTcsVoucherLines({ tcsPaise }) {
  if (!Number.isSafeInteger(tcsPaise) || tcsPaise <= 0) {
    throw new UnbalancedVoucher('TCS amount must be a positive integer in paise');
  }
  return buildVoucher([dr(ACC.DEBTORS, tcsPaise), cr(ACC.TCS_PAYABLE, tcsPaise)]);
}

/**
 * Journal entry for a credit note.
 *
 * Mirrors saleVoucherLines with sides swapped, then drops zero-value lines
 * (which happens automatically because buildVoucher filters them) and adds
 * GST Not Recoverable when tax_adjusted = 0.
 *
 * @param totalPaise - amount actually refunded, after rounding (positive magnitude)
 * @param taxablePaise, cgstPaise, sgstPaise, igstPaise - each a positive magnitude
 * @param cogsReversedPaise - cost put back into lots (positive)
 * @param paymentMode - original sale mode (context only; never selects refund settlement)
 * @param refundMode - how the money actually went back (credit_note.refund_mode)
 * @param stockReturnMode - 'original_lot', 'new_lot', 'none'
 * @param taxAdjusted - 0 if GST cannot be reversed, 1 if it can
 * @param registration - snapshot from the note
 */
export function creditNoteVoucherLines({
  totalPaise,
  goodsTaxablePaise,
  serviceTaxablePaise,
  cgstPaise,
  sgstPaise,
  igstPaise,
  roundOffPaise,
  cogsReversedPaise,
  stockReturnMode,
  taxAdjusted,
  paymentMode,             // original sale's mode (for sale refund)
  refundMode,              // how cash goes back (may differ)
  registration,
}) {
  // Require a literal supported mode: object-key coercion or inherited names
  // must not turn malformed input into a settlement account.
  if (!PAYMENT_MODES.includes(refundMode)) throw new Error('unknown refund mode');
  const lines = [];

  // Credit the account actually used for this refund. A card-origin sale
  // refunded in cash reduces Cash, not Bank; no fictitious transfer is needed.
  // Missing/unknown refund modes must fail, not fall back to the sale's mode.
  lines.push(cr(issueSettlementAccount(refundMode), totalPaise));

  // Revenue is debited.
  lines.push(dr(ACC.SALES, goodsTaxablePaise));
  lines.push(dr(ACC.SERVICE_INCOME, serviceTaxablePaise));

  // Output GST is reversed if tax_adjusted, otherwise unrecoverable expense.
  if (taxAdjusted === 1) {
    lines.push(dr(ACC.OUTPUT_CGST, cgstPaise));
    lines.push(dr(ACC.OUTPUT_SGST, sgstPaise));
    lines.push(dr(ACC.OUTPUT_IGST, igstPaise));
  } else {
    // Financial/commercial credit note — GST cannot be reclaimed from the government.
    lines.push(dr(ACC.GST_NOT_RECOVERABLE, cgstPaise + sgstPaise + igstPaise));
  }

  // Round off adjustment (signed as in sale).
  lines.push(
    roundOffPaise >= 0
      ? dr(ACC.ROUND_OFF, roundOffPaise)
      : cr(ACC.ROUND_OFF, -roundOffPaise)
  );

  // COGS reversal: Cr COGS, Dr Stock or Goods Written Off.
  if (cogsReversedPaise > 0) {
    lines.push(cr(ACC.COGS, cogsReversedPaise));
    if (stockReturnMode === 'none') {
      // Cost written off as a loss (goods came back damaged or not at all).
      lines.push(dr(ACC.GOODS_WRITTEN_OFF, cogsReversedPaise));
    } else {
      // Cost restored to stock.
      lines.push(dr(ACC.STOCK, cogsReversedPaise));
    }
  }

  return buildVoucher(lines);
}

/**
 * Statements that write a voucher and its lines.
 *
 * D1's batch() returns nothing to thread between statements, so the lines cannot
 * be given the voucher's id directly — it has to be resolved by sub-select.
 *
 * MAX(id) is that sub-select, matching the pattern lotInsert() already uses. It
 * is correct because batch() is ONE transaction executed in order: the voucher
 * INSERT immediately precedes its line INSERTs, so MAX(id) is that voucher, and
 * a concurrent transaction's uncommitted rows are not visible. It also stays
 * correct if a caller ever posts two vouchers in one batch, since each group of
 * lines runs after its own voucher.
 *
 * It replaces a sub-select on (type, ref), which was WRONG for a null ref. A
 * cash purchase with no supplier invoice number has ref = NULL — the common case
 * for a small shop buying from a local market — and `WHERE type = ? AND ref IS
 * NULL` matches the FIRST such voucher, not the one just inserted. So the second
 * null-ref purchase's lines were attached to the first purchase's voucher.
 *
 * The partial index `UNIQUE (type, ref) WHERE ref IS NOT NULL` does not
 * constrain null refs, so nothing prevented two of them existing, and the trial
 * balance still netted to zero because every line was present and balanced —
 * just on the wrong voucher. Silent misattribution that no aggregate check could
 * detect. See test/ledger.test.js.
 *
 * Idempotency is scoped to the caller's company and comes from its source key
 * plus the (company_id, type, ref) unique index on the voucher INSERT.
 */
export function voucherStatements(db, { type, ref, narration, date }, lines, companyId = null) {
  const companyColumn = companyId === null ? '' : ', company_id';
  const companyValue = companyId === null ? '' : ', ?';
  const voucherBinds = companyId === null
    ? [type, ref ?? null, narration ?? '', date ?? null]
    : [type, ref ?? null, narration ?? '', date ?? null, companyId];
  const vid = companyId === null
    ? '(SELECT MAX(id) FROM vouchers)'
    : '(SELECT MAX(id) FROM vouchers WHERE company_id = ?)';

  return [
    db.prepare(
      `INSERT INTO vouchers (type, ref, narration, date${companyColumn})
       VALUES (?, ?, ?, COALESCE(?, CURRENT_TIMESTAMP)${companyValue})`
    ).bind(...voucherBinds),

    ...lines.map(l =>
      db.prepare(
        `INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise${companyColumn})
         VALUES (${vid}, ?, ?, ?${companyValue})`
      ).bind(...(companyId === null
        ? [l.account, l.debit, l.credit]
        : [companyId, l.account, l.debit, l.credit, companyId]))
    ),
  ];
}

/**
 * Trial balance: every account with a movement, and the net of all of them.
 *
 * `net` exists to be asserted on. Double-entry's whole guarantee is that it is
 * zero; if it ever is not, something wrote to voucher_lines without going
 * through buildVoucher.
 */
// Calendar-date reports supply to_exclusive; `to` retains the inclusive raw
// timestamp contract used by legacy callers. Neither path changes postings.
export async function trialBalance(db, { from = null, to = null, to_exclusive = null, companyId = null } = {}) {
  const where = [];
  const binds = [];
  if (from) { where.push('v.date >= ?'); binds.push(from); }
  if (to_exclusive) { where.push('v.date < ?'); binds.push(to_exclusive); }
  else if (to) { where.push('v.date <= ?'); binds.push(to); }
  if (companyId !== null) { where.push('v.company_id = ?'); binds.push(companyId); }
  const clause = where.length ? `WHERE ${where.join(' AND ')}` : '';

  const { results } = await db
    .prepare(
      `SELECT a.code, a.name, a.type,
              COALESCE(SUM(vl.debit_paise), 0)  AS debit_paise,
              COALESCE(SUM(vl.credit_paise), 0) AS credit_paise
         FROM voucher_lines vl
         JOIN vouchers v ON v.id = vl.voucher_id
         JOIN accounts a ON a.code = vl.account_code
         ${clause}
         GROUP BY a.code
         HAVING debit_paise > 0 OR credit_paise > 0
         ORDER BY a.code`
    )
    .bind(...binds)
    .all();

  const totalDebit = results.reduce((s, r) => s + r.debit_paise, 0);
  const totalCredit = results.reduce((s, r) => s + r.credit_paise, 0);

  return {
    accounts: results.map(r => ({ ...r, balance_paise: r.debit_paise - r.credit_paise })),
    totalDebit,
    totalCredit,
    net: totalDebit - totalCredit,   // must be 0
  };
}
