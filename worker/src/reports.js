/**
 * Read-only accounting reports.
 *
 * Report money is always integer paise. Dates supplied by the API are India
 * business dates; SQL receives UTC bounds for a half-open interval.
 */

import { trialBalance } from './ledger.js';
import { stockReport } from './fifo.js';

const IST_MINUTES = 330;
const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

export class InvalidReportPeriod extends Error {}

const dateOnly = date => date.toISOString().slice(0, 10);

function validDate(value, name) {
  if (typeof value !== 'string' || !DATE_RE.test(value)) {
    throw new InvalidReportPeriod(`${name} must be YYYY-MM-DD`);
  }
  const [y, m, d] = value.split('-').map(Number);
  const check = new Date(Date.UTC(y, m - 1, d));
  if (check.getUTCFullYear() !== y || check.getUTCMonth() !== m - 1 || check.getUTCDate() !== d) {
    throw new InvalidReportPeriod(`${name} is not a valid calendar date`);
  }
  return value;
}

const todayInIndia = () => dateOnly(new Date(Date.now() + IST_MINUTES * 60_000));

function fyStartDate(onOrBefore, fyStart = '04-01') {
  const day = validDate(onOrBefore, 'to');
  const mmdd = /^(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$/.test(fyStart) ? fyStart : '04-01';
  const year = Number(day.slice(0, 4)) - (day.slice(5) < mmdd ? 1 : 0);
  return `${year}-${mmdd}`;
}

async function reportPeriod(db, options = {}) {
  const to = options.to ?? todayInIndia();
  if (options.from != null) return periodBounds({ from: options.from, to });
  const setting = options.companyId == null
    ? await db.prepare("SELECT value FROM settings WHERE key = 'fy_start'").first()
    : await db.prepare("SELECT value FROM settings WHERE company_id = ? AND key = 'fy_start'")
      .bind(options.companyId).first();
  return periodBounds({ from: fyStartDate(to, setting?.value ?? '04-01'), to });
}

/** Convert an India calendar date to the UTC timestamp at its IST midnight. */
export function istStart(date) {
  const day = validDate(date, 'date');
  const [y, m, d] = day.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d) - IST_MINUTES * 60_000)
    .toISOString().slice(0, 19).replace('T', ' ');
}

/**
 * Normalise an inclusive business-date range to [from, to_exclusive).
 * `to` remains the supplied inclusive date in the response for UI display.
 */
export function periodBounds({ from = '1970-01-01', to = todayInIndia() } = {}) {
  const start = validDate(from, 'from');
  const end = validDate(to, 'to');
  if (start > end) throw new InvalidReportPeriod('from must not be after to');
  const next = new Date(`${end}T00:00:00Z`);
  next.setUTCDate(next.getUTCDate() + 1);
  const toExclusiveDate = dateOnly(next);
  return {
    timezone: 'Asia/Kolkata',
    from: start,
    to: end,
    to_exclusive: toExclusiveDate,
    from_utc: istStart(start),
    to_exclusive_utc: istStart(toExclusiveDate),
  };
}

export function asOfBounds({ as_of = todayInIndia() } = {}) {
  const day = validDate(as_of, 'as_of');
  const { to_exclusive, to_exclusive_utc } = periodBounds({ from: day, to: day });
  return { as_of: day, to_exclusive, to_exclusive_utc };
}

const money = value => Number(value ?? 0);
const natural = (type, raw) => type === 'asset' || type === 'expense' ? money(raw) : -money(raw);
const sum = (rows, key) => rows.reduce((total, row) => total + money(row[key]), 0);
const accountSql = companyId => `
  SELECT a.code, a.name, a.type,
         COALESCE(SUM(CASE WHEN v.date < ? THEN vl.debit_paise - vl.credit_paise ELSE 0 END), 0) AS opening_raw_paise,
         COALESCE(SUM(CASE WHEN v.date >= ? AND v.date < ? THEN vl.debit_paise - vl.credit_paise ELSE 0 END), 0) AS movement_raw_paise,
         COALESCE(SUM(CASE WHEN v.date < ? THEN vl.debit_paise - vl.credit_paise ELSE 0 END), 0) AS closing_raw_paise
    FROM accounts a
    LEFT JOIN voucher_lines vl ON vl.account_code = a.code
   LEFT JOIN vouchers v ON v.id = vl.voucher_id${companyId == null ? '' : ' AND v.company_id = ?'}
   GROUP BY a.code, a.name, a.type
   ORDER BY a.code`;

async function accountRolls(db, bounds, fromUtc = bounds.from_utc, companyId = null) {
  const binds = [fromUtc, fromUtc, bounds.to_exclusive_utc, bounds.to_exclusive_utc];
  if (companyId != null) binds.push(companyId);
  const { results } = await db.prepare(accountSql(companyId)).bind(...binds).all();
  return results.map(row => ({
    code: row.code, name: row.name, type: row.type,
    opening_paise: natural(row.type, row.opening_raw_paise),
    movement_paise: natural(row.type, row.movement_raw_paise),
    closing_paise: natural(row.type, row.closing_raw_paise),
  }));
}

const reportMeta = period => ({
  period: {
    timezone: period.timezone,
    from: period.from,
    to: period.to,
    to_exclusive: period.to_exclusive,
  },
  currency: 'INR',
  unit: 'paise',
});

// Legacy trial-balance callers may supply UTC SQL or ISO timestamps. Validate
// them explicitly: a typo in a business date must not become an unbounded query.
function trialBound(value, name) {
  if (value == null) return null;
  if (typeof value === 'string' && DATE_RE.test(value)) {
    validDate(value, name);
    return { day: value, utc: istStart(value) };
  }
  const match = typeof value === 'string' && value.match(
    /^(\d{4}-\d{2}-\d{2})[ T](\d{2}):(\d{2}):(\d{2})(\.\d{1,3})?(Z|[+-]\d{2}:\d{2})?$/
  );
  if (!match) throw new InvalidReportPeriod(`${name} must be YYYY-MM-DD or a valid timestamp`);
  validDate(match[1], name);
  if (Number(match[2]) > 23 || Number(match[3]) > 59 || Number(match[4]) > 59) {
    throw new InvalidReportPeriod(`${name} is not a valid timestamp`);
  }
  const instant = new Date(`${match[1]}T${match[2]}:${match[3]}:${match[4]}${match[5] ?? ''}${match[6] ?? 'Z'}`);
  if (!Number.isFinite(instant.getTime())) throw new InvalidReportPeriod(`${name} is not a valid timestamp`);
  const utc = instant.toISOString().replace('T', ' ').replace(/(?:\.000)?Z$/, '');
  return { utc };
}

/** Raw debit/credit control: IST business dates are half-open; legacy raw end
 * timestamps remain inclusive. With no dates, retain the all-time report. */
export async function reportTrialBalance(db, options = {}) {
  const from = trialBound(options.from, 'from');
  const to = trialBound(options.to, 'to');
  if (!from && !to) {
    const tb = await trialBalance(db, { companyId: options.companyId ?? null });
    return { ...tb, balanced: tb.net === 0 };
  }
  if ((from && !from.day) || (to && !to.day)) {
    const end = to?.day ? periodBounds({ from: to.day, to: to.day }).to_exclusive_utc : to?.utc;
    if (from && end && (to?.day ? from.utc >= end : from.utc > end)) {
      throw new InvalidReportPeriod('from must not be after to');
    }
    const tb = await trialBalance(db, {
      from: from?.utc,
      companyId: options.companyId ?? null,
      ...(to?.day ? { to_exclusive: end } : { to: end }),
    });
    return { ...tb, balanced: tb.net === 0 };
  }
  const period = periodBounds({ from: from?.day, to: to?.day });
  const tb = await trialBalance(db, {
    from: period.from_utc, to_exclusive: period.to_exclusive_utc,
    companyId: options.companyId ?? null,
  });
  return { ...reportMeta(period), ...tb, balanced: tb.net === 0 };
}

export async function reportProfitLoss(db, options = {}) {
  const period = await reportPeriod(db, options);
  const { results } = await db.prepare(
    `SELECT a.code, a.name, a.type,
            COALESCE(SUM(vl.debit_paise), 0) AS debit_paise,
            COALESCE(SUM(vl.credit_paise), 0) AS credit_paise
       FROM accounts a
       JOIN voucher_lines vl ON vl.account_code = a.code
       JOIN vouchers v ON v.id = vl.voucher_id
      WHERE a.type IN ('income', 'expense')
         AND v.date >= ? AND v.date < ?${options.companyId == null ? '' : ' AND v.company_id = ?'}
      GROUP BY a.code, a.name, a.type
      ORDER BY a.code`
   ).bind(...(options.companyId == null
     ? [period.from_utc, period.to_exclusive_utc]
     : [period.from_utc, period.to_exclusive_utc, options.companyId])).all();

  const lines = results.map(row => ({
    code: row.code,
    name: row.name,
    type: row.type,
    amount_paise: row.type === 'income'
      ? money(row.credit_paise) - money(row.debit_paise)
      : money(row.debit_paise) - money(row.credit_paise),
  })).filter(row => row.amount_paise !== 0);
  const goods = lines.filter(row => row.code === '4000').reduce((s, r) => s + r.amount_paise, 0);
  const services = lines.filter(row => row.code === '4100').reduce((s, r) => s + r.amount_paise, 0);
  const otherRevenue = lines.filter(row => row.type === 'income' && !['4000', '4100'].includes(row.code))
    .reduce((s, r) => s + r.amount_paise, 0);
  const cogs = lines.find(row => row.code === '5000')?.amount_paise ?? 0;
  const expenses = lines.filter(row => row.type === 'expense' && row.code !== '5000');
  const totalRevenue = goods + services + otherRevenue;
  const totalExpenses = cogs + sum(expenses, 'amount_paise');

  const zeroCost = await db.prepare(
    `SELECT EXISTS(
       SELECT 1 FROM cogs_allocations ca
       JOIN sale_lines sl ON sl.id = ca.sale_line_id
       JOIN sales s ON s.client_ref = sl.sale_ref
       JOIN stock_lots l ON l.id = ca.lot_id
       WHERE s.sold_at >= ? AND s.sold_at < ? AND l.cost_in_paise = 0
         ${options.companyId == null ? '' : 'AND s.company_id = ?'}
      ) AS found`
   ).bind(...(options.companyId == null
     ? [period.from_utc, period.to_exclusive_utc]
     : [period.from_utc, period.to_exclusive_utc, options.companyId])).first();

  return {
    ...reportMeta(period),
    revenue: {
      goods_paise: goods,
      services_paise: services,
      other_paise: otherRevenue,
      total_paise: totalRevenue,
    },
    cost_of_goods_sold_paise: cogs,
    gross_profit_paise: totalRevenue - cogs,
    expenses,
    total_other_expenses_paise: sum(expenses, 'amount_paise'),
    net_profit_paise: totalRevenue - totalExpenses,
    zero_cost_opening_stock_caveat: Boolean(zeroCost?.found),
  };
}

export async function reportBalanceSheet(db, options = {}) {
  const to = options.as_of ?? options.to ?? todayInIndia();
  const period = await reportPeriod(db, { from: options.from, to });
  const rolls = await accountRolls(db, period, period.from_utc, options.companyId ?? null);
  const closing = rolls.filter(row => row.closing_paise !== 0);
  const assets = closing.filter(row => row.type === 'asset');
  const liabilities = closing.filter(row => row.type === 'liability');
  const equity = closing.filter(row => row.type === 'equity');
  // A reversal can zero the closing balance while still moving period earnings.
  const income = rolls.filter(row => row.type === 'income');
  const expenses = rolls.filter(row => row.type === 'expense');
  const earnings = sum(income, 'closing_paise') - sum(expenses, 'closing_paise');
  const periodNetProfit = sum(income, 'movement_paise') - sum(expenses, 'movement_paise');
  const assetsTotal = sum(assets, 'closing_paise');
  const liabilitiesTotal = sum(liabilities, 'closing_paise');
  const postedEquity = sum(equity, 'closing_paise');
  const liabilitiesAndEquity = liabilitiesTotal + postedEquity + earnings;

  const group = codes => closing.filter(row => codes.includes(row.code));
  const grouped = codes => sum(group(codes), 'closing_paise');
  return {
    ...reportMeta(period),
    as_of: period.to,
    assets: {
      accounts: assets,
      cash_paise: grouped(['1000']),
      bank_paise: grouped(['1010']),
      sundry_debtors_paise: grouped(['1100']),
      stock_in_hand_paise: grouped(['1200']),
      input_gst_paise: grouped(['1300', '1310', '1320']),
      other_assets_paise: sum(assets, 'closing_paise') - grouped(['1000', '1010', '1100', '1200', '1300', '1310', '1320']),
    },
    liabilities: {
      accounts: liabilities,
      sundry_creditors_paise: grouped(['2000']),
      output_gst_paise: grouped(['2100', '2110', '2120']),
      other_liabilities_paise: sum(liabilities, 'closing_paise') - grouped(['2000', '2100', '2110', '2120']),
    },
    equity: {
      accounts: equity,
      capital_paise: grouped(['3000']),
      opening_stock_adjustment_paise: grouped(['3100']),
      other_equity_paise: sum(equity, 'closing_paise') - grouped(['3000', '3100']),
    },
    account_rolls: rolls,
    earnings_to_date_paise: earnings,
    period_net_profit_paise: periodNetProfit,
    totals: {
      assets_paise: assetsTotal,
      liabilities_and_equity_paise: liabilitiesAndEquity,
    },
    balanced: assetsTotal === liabilitiesAndEquity,
  };
}

/** Current party sub-ledger balances, scoped to the active company. */
export async function reportPartyBalances(db, options = {}) {
  const { companyId, partyType } = options;
  if (partyType !== 'customer' && partyType !== 'supplier') {
    throw new InvalidReportPeriod('party_type must be customer or supplier');
  }

  // Match partyLedger(): natural receivables/payables increase from customer
  // invoices and correctly directed opening balances, and reduce by receipts,
  // supplier payments, and credit notes posted to Sundry Debtors. Inactive
  // parties remain here so balances never disappear when a master is deactivated.
  const { results } = await db.prepare(`
    WITH movements AS (
      SELECT id AS party_id,
        CASE
          WHEN (party_type = 'customer' AND opening_balance_dir = 'dr')
            OR (party_type = 'supplier' AND opening_balance_dir = 'cr')
          THEN opening_balance_paise
          ELSE -opening_balance_paise
        END AS delta_paise
      FROM parties
      WHERE company_id = ? AND opening_balance_dir != 'none'
      UNION ALL
      SELECT party_id, amount_paise
      FROM party_invoices
      WHERE company_id = ?
      UNION ALL
      SELECT s.party_id, -cn.total_paise
      FROM credit_notes cn
      JOIN sales s ON s.client_ref = cn.sale_ref AND s.company_id = cn.company_id
      WHERE cn.company_id = ? AND s.company_id = ? AND cn.refund_mode = 'credit'
      UNION ALL
      SELECT party_id, -amount_paise
      FROM party_transactions
      WHERE company_id = ?
      UNION ALL
      SELECT from_party_id AS party_id, -amount_paise
      FROM party_transfers
      WHERE company_id = ?
      UNION ALL
      SELECT to_party_id AS party_id, amount_paise
      FROM party_transfers
      WHERE company_id = ?
    ), balances AS (
      SELECT party_id, SUM(delta_paise) AS outstanding_paise
      FROM movements
      GROUP BY party_id
    )
    SELECT p.id, p.code, p.name, p.party_type,
           COALESCE(b.outstanding_paise, 0) AS outstanding_paise
    FROM parties p
    LEFT JOIN balances b ON b.party_id = p.id
    WHERE p.company_id = ? AND p.party_type = ?
      AND COALESCE(b.outstanding_paise, 0) != 0
    ORDER BY ABS(COALESCE(b.outstanding_paise, 0)) DESC, p.name COLLATE NOCASE, p.id
  `).bind(companyId, companyId, companyId, companyId, companyId, companyId, companyId, companyId, partyType).all();

  return { party_type: partyType, parties: results };
}

/** Invoice balances after source-linked debtor credit notes and FIFO receipts. */
export async function reportPartyInvoiceBalances(db, options = {}) {
  const period = await reportPeriod(db, options);
  const asOf = options.as_of ?? period.to;
  const asOfPeriod = periodBounds({ from: asOf, to: asOf });
  const companyId = options.companyId;
  if (companyId == null) throw new InvalidReportPeriod('companyId is required');

  const { results: parties } = await db.prepare(`
    SELECT id, code, name, party_type, opening_balance_paise, opening_balance_dir, opening_balance_as_on
    FROM parties WHERE company_id = ? AND party_type IN ('customer', 'supplier')
  `).bind(companyId).all();
  const { results: invoices } = await db.prepare(`
    SELECT pi.party_id, pi.sale_ref, pi.invoice_date, pi.amount_paise
    FROM party_invoices pi
    JOIN parties p ON p.id = pi.party_id AND p.company_id = pi.company_id AND p.party_type = 'customer'
    WHERE pi.company_id = ? AND pi.invoice_date < ?
    ORDER BY pi.party_id, pi.invoice_date, pi.id
  `).bind(companyId, asOfPeriod.to_exclusive).all();
  const { results: partyTransactions } = await db.prepare(`
    SELECT t.id, t.party_id, p.name AS party_name, p.party_type, t.kind,
           CASE WHEN t.settlement_kind = 'split' THEN 'split' ELSE t.mode END AS mode,
           t.settlement_kind,
           t.amount_paise, t.discount_paise, t.txn_date, t.narration, t.client_ref, t.voucher_ref,
           t.payment_in_no, t.allocation_mode
    FROM party_transactions t
    JOIN parties p ON p.id = t.party_id AND p.company_id = t.company_id
    WHERE t.company_id = ? AND t.txn_date < ?
    ORDER BY t.party_id, t.txn_date, t.id
  `).bind(companyId, asOfPeriod.to_exclusive).all();
  const { results: partySettlementRows } = await db.prepare(`
    SELECT s.client_ref, s.mode, s.amount_paise
    FROM party_transaction_settlements s
    JOIN party_transactions t ON t.company_id = s.company_id AND t.client_ref = s.client_ref
    WHERE s.company_id = ? AND t.txn_date < ? AND t.settlement_kind = 'split'
    ORDER BY s.client_ref, s.mode
  `).bind(companyId, asOfPeriod.to_exclusive).all();
  const settlementsByTransaction = new Map();
  for (const row of partySettlementRows) {
    const breakdown = settlementsByTransaction.get(row.client_ref) ?? [];
    breakdown.push({ mode: row.mode, amount_paise: money(row.amount_paise) });
    settlementsByTransaction.set(row.client_ref, breakdown);
  }
  const { results: transactionAllocations } = await db.prepare(`
    SELECT a.client_ref, a.document_kind, a.document_ref, a.amount_paise
    FROM party_transaction_allocations a
    JOIN party_transactions t ON t.company_id = a.company_id AND t.client_ref = a.client_ref
    WHERE a.company_id = ? AND t.txn_date < ?
    ORDER BY a.client_ref, a.document_kind, a.document_ref
  `).bind(companyId, asOfPeriod.to_exclusive).all();
  const { results: notes } = await db.prepare(`
    SELECT s.party_id, cn.sale_ref, cn.total_paise, cn.note_date, cn.client_ref
    FROM credit_notes cn
    JOIN sales s ON s.client_ref = cn.sale_ref AND s.company_id = cn.company_id
    JOIN parties p ON p.id = s.party_id AND p.company_id = s.company_id AND p.party_type = 'customer'
    WHERE cn.company_id = ? AND cn.refund_mode = 'credit' AND cn.note_date < ?
    ORDER BY s.party_id, cn.note_date, cn.client_ref
  `).bind(companyId, asOfPeriod.to_exclusive).all();

  const { results: purchases } = await db.prepare(`
    SELECT p.id AS purchase_id, p.party_id, p.supplier_name, p.supplier_inv_no,
           p.invoice_date, p.total_paise, p.payment_mode, pt.name AS party_name
    FROM purchases p
    JOIN parties pt ON pt.id = p.party_id AND pt.company_id = p.company_id AND pt.party_type = 'supplier'
    WHERE p.company_id = ? AND p.invoice_date < ?
    ORDER BY p.party_id, p.invoice_date, p.id
  `).bind(companyId, asOfPeriod.to_exclusive).all();
  const { results: debitNotes } = await db.prepare(`
    SELECT dn.purchase_id, dn.total_paise, dn.note_date, dn.client_ref
    FROM purchase_debit_notes dn
    JOIN purchases p ON p.id = dn.purchase_id AND p.company_id = dn.company_id
    JOIN parties pt ON pt.id = p.party_id AND pt.company_id = p.company_id AND pt.party_type = 'supplier'
    WHERE dn.company_id = ? AND p.payment_mode = 'credit' AND dn.note_date < ?
    ORDER BY p.party_id, dn.note_date, dn.client_ref
  `).bind(companyId, asOfPeriod.to_exclusive).all();

  const byParty = new Map(parties.map(p => [p.id, { party: p, invoices: [], receipts: [], notes: [], transactions: [], purchases: [], debitNotes: [] }]));
  for (const inv of invoices) byParty.get(inv.party_id)?.invoices.push({ ...inv, remaining: Number(inv.amount_paise) });
  for (const purchase of purchases) {
    if (purchase.payment_mode === 'credit') {
      byParty.get(purchase.party_id)?.purchases.push({ ...purchase, remaining: Number(purchase.total_paise) });
    } else {
      byParty.get(purchase.party_id)?.purchases.push({ ...purchase, remaining: 0 });
    }
  }
  for (const txn of partyTransactions) {
    const bucket = byParty.get(txn.party_id);
    if (!bucket) continue;
    bucket.transactions.push(txn);
    if (txn.kind === 'receipt') bucket.receipts.push(txn);
  }
  for (const note of notes) byParty.get(note.party_id)?.notes.push(note);
  for (const note of debitNotes) {
    const purchase = purchases.find(row => row.purchase_id === note.purchase_id);
    if (purchase) byParty.get(purchase.party_id)?.debitNotes.push(note);
  }
  const result = [];
  const resultPurchases = [];
  const receiptUsage = new Map();
  const paymentUsage = new Map();
  const allocationsByTransaction = new Map();
  for (const allocation of transactionAllocations) {
    const rows = allocationsByTransaction.get(allocation.client_ref) ?? [];
    rows.push({
      document_kind: allocation.document_kind,
      document_ref: allocation.document_ref,
      amount_paise: Number(allocation.amount_paise),
    });
    allocationsByTransaction.set(allocation.client_ref, rows);
  }
  const resultTransactions = [];
  const allTimeOpenInvoices = [];
  let allTimeOutstandingPaise = 0;
  let allTimeOpenInvoiceCount = 0;
  for (const { party, invoices: partyInvoices, receipts: partyReceipts, notes: partyNotes, transactions: partyTxns, purchases: partyPurchases, debitNotes: partyDebitNotes } of byParty.values()) {
    let availableCredit = 0;
    const creditSources = [];
    let openingDebitRemaining = party.opening_balance_dir === 'dr'
      && (!party.opening_balance_as_on || party.opening_balance_as_on <= asOf)
      ? Number(party.opening_balance_paise ?? 0) : 0;
    // A customer opening credit is available to settle the oldest invoices.
    if (party.opening_balance_dir === 'cr' && (!party.opening_balance_as_on || party.opening_balance_as_on <= asOf)) {
      const openingCredit = Number(party.opening_balance_paise ?? 0);
      availableCredit += openingCredit;
      if (openingCredit > 0) creditSources.push({ kind: 'opening', remaining: openingCredit });
    }
    const linkedNotes = new Map();
    for (const note of partyNotes) {
      const amount = Number(note.total_paise);
      const linked = partyInvoices.find(inv => inv.sale_ref === note.sale_ref);
      let applied = 0;
      if (linked) {
        applied = Math.min(linked.remaining, amount);
        linked.remaining -= applied;
        linkedNotes.set(note.sale_ref, (linkedNotes.get(note.sale_ref) ?? 0) + applied);
        availableCredit += amount - applied;
      } else availableCredit += amount;
      if (amount > applied) creditSources.push({ kind: 'credit_note', remaining: amount - applied });
    }
    // Explicit links are honoured before automatic FIFO credits. This keeps a
    // user's saved invoice choice stable while unallocated value stays unused.
    for (const receipt of partyReceipts.filter(r => r.txn_date <= asOf && r.allocation_mode === 'manual')) {
      const allocations = allocationsByTransaction.get(receipt.client_ref) ?? [];
      let used = 0;
      for (const allocation of allocations) {
        if (allocation.document_kind !== 'sale_invoice') continue;
        const invoice = partyInvoices.find(row => row.sale_ref === allocation.document_ref);
        if (!invoice) continue;
        const applied = Math.min(invoice.remaining, allocation.amount_paise);
        invoice.remaining -= applied;
        used += applied;
      }
      receiptUsage.set(receipt.id, used);
    }
    const credits = [
      ...partyReceipts.filter(r => r.txn_date <= asOf && r.allocation_mode !== 'manual')
        .map(r => ({ date: r.txn_date, id: r.id, amount: Number(r.amount_paise) })),
    ].sort((a, b) => a.date.localeCompare(b.date) || a.id - b.id);
    for (const credit of credits) {
      availableCredit += credit.amount;
      creditSources.push({ kind: 'receipt', receiptId: credit.id, remaining: credit.amount });
    }
    const debits = [
      ...(openingDebitRemaining > 0 ? [{ opening: true, date: party.opening_balance_as_on ?? '', remaining: openingDebitRemaining }] : []),
      ...partyInvoices.map(inv => ({ invoice: inv, date: inv.invoice_date, remaining: inv.remaining })),
    ].sort((a, b) => a.date.localeCompare(b.date));
    for (const debit of debits) {
      if (availableCredit <= 0) break;
      const applied = Math.min(debit.remaining, availableCredit);
      debit.remaining -= applied;
      availableCredit -= applied;
      let toAllocate = applied;
      for (const source of creditSources) {
        if (toAllocate === 0) break;
        if (source.remaining === 0) continue;
        const sourceApplied = Math.min(source.remaining, toAllocate);
        source.remaining -= sourceApplied;
        toAllocate -= sourceApplied;
        if (source.kind === 'receipt') {
          receiptUsage.set(source.receiptId, (receiptUsage.get(source.receiptId) ?? 0) + sourceApplied);
        }
      }
      if (debit.opening) openingDebitRemaining = debit.remaining;
      else if (debit.invoice) debit.invoice.remaining = debit.remaining;
    }
    for (const inv of partyInvoices) {
      const invoiceInstant = new Date(`${String(inv.invoice_date).replace(' ', 'T')}Z`);
      invoiceInstant.setUTCMinutes(invoiceInstant.getUTCMinutes() + IST_MINUTES);
      const invoiceDate = dateOnly(invoiceInstant);
      const noteApplied = linkedNotes.get(inv.sale_ref) ?? 0;
      const paid = Number(inv.amount_paise) - noteApplied - inv.remaining;
      if (inv.remaining > 0) {
        if (!Number.isSafeInteger(inv.remaining) || !Number.isSafeInteger(allTimeOutstandingPaise + inv.remaining)) {
          throw new Error('all-time invoice outstanding exceeds the safe integer paise range');
        }
        allTimeOutstandingPaise += inv.remaining;
        allTimeOpenInvoiceCount += 1;
        allTimeOpenInvoices.push({
          sale_ref: inv.sale_ref, party_id: party.id, party_code: party.code, party_name: party.name,
          invoice_date: invoiceDate, outstanding_paise: inv.remaining,
        });
        allTimeOpenInvoices.sort((a, b) => a.invoice_date.localeCompare(b.invoice_date) || a.sale_ref.localeCompare(b.sale_ref));
        if (allTimeOpenInvoices.length > 5) allTimeOpenInvoices.pop();
      }
      if (invoiceDate < period.from || invoiceDate > period.to) continue;
      result.push({
        sale_ref: inv.sale_ref, party_id: party.id, party_code: party.code, party_name: party.name,
        invoice_date: invoiceDate, amount_paise: Number(inv.amount_paise),
        credit_note_paise: noteApplied, paid_paise: paid,
        outstanding_paise: inv.remaining,
        status: inv.remaining === 0
          ? (noteApplied === Number(inv.amount_paise) && paid === 0 ? 'credited' : 'paid')
          : paid > 0 ? 'partial' : noteApplied > 0 ? 'partial_credit' : 'unpaid',
      });
    }

    const purchaseNoteApplied = new Map();
    const purchaseCredits = [];
    const isSupplier = party.party_type === 'supplier';
    let supplierAvailableCredit = isSupplier && party.opening_balance_dir === 'dr'
      && (!party.opening_balance_as_on || party.opening_balance_as_on <= asOf)
      ? Number(party.opening_balance_paise ?? 0) : 0;
    if (supplierAvailableCredit > 0) {
      purchaseCredits.push({ kind: 'advance', remaining: supplierAvailableCredit });
    }
    if (isSupplier) {
      for (const note of partyDebitNotes) {
        const purchase = partyPurchases.find(row => row.purchase_id === note.purchase_id);
        if (!purchase || purchase.payment_mode !== 'credit') continue;
        const amount = Number(note.total_paise);
        const applied = Math.min(purchase.remaining, amount);
        purchase.remaining -= applied;
        purchaseNoteApplied.set(purchase.purchase_id, (purchaseNoteApplied.get(purchase.purchase_id) ?? 0) + applied);
        const excess = amount - applied;
        supplierAvailableCredit += excess;
        if (excess > 0) purchaseCredits.push({ kind: 'debit_note', remaining: excess });
      }
      const payouts = partyTxns
        .filter(txn => txn.kind === 'payment' && txn.txn_date <= asOf && txn.allocation_mode === 'manual')
        .sort((a, b) => a.txn_date.localeCompare(b.txn_date) || a.id - b.id);
      for (const payout of payouts) {
        let used = 0;
        for (const allocation of allocationsByTransaction.get(payout.client_ref) ?? []) {
          if (allocation.document_kind !== 'purchase_invoice') continue;
          const purchase = partyPurchases.find(row => String(row.purchase_id) === allocation.document_ref);
          if (!purchase || purchase.payment_mode !== 'credit') continue;
          const applied = Math.min(purchase.remaining, allocation.amount_paise);
          purchase.remaining -= applied;
          used += applied;
        }
        paymentUsage.set(payout.id, used);
      }
      const payoutsFifo = partyTxns
        .filter(txn => txn.kind === 'payment' && txn.txn_date <= asOf && txn.allocation_mode !== 'manual')
        .sort((a, b) => a.txn_date.localeCompare(b.txn_date) || a.id - b.id);
      for (const payout of payoutsFifo) {
        const amount = Number(payout.amount_paise);
        supplierAvailableCredit += amount;
        purchaseCredits.push({ kind: 'payment', paymentId: payout.id, remaining: amount });
      }
      const payablePurchases = partyPurchases
        .filter(purchase => purchase.payment_mode === 'credit')
        .sort((a, b) => a.invoice_date.localeCompare(b.invoice_date) || a.purchase_id - b.purchase_id);
      for (const purchase of payablePurchases) {
        if (supplierAvailableCredit <= 0) break;
        const applied = Math.min(purchase.remaining, supplierAvailableCredit);
        purchase.remaining -= applied;
        supplierAvailableCredit -= applied;
        let toAllocate = applied;
        for (const source of purchaseCredits) {
          if (toAllocate === 0) break;
          if (source.remaining === 0) continue;
          const sourceApplied = Math.min(source.remaining, toAllocate);
          source.remaining -= sourceApplied;
          toAllocate -= sourceApplied;
          if (source.kind === 'payment') {
            paymentUsage.set(source.paymentId, (paymentUsage.get(source.paymentId) ?? 0) + sourceApplied);
          }
        }
      }
    }
    for (const purchase of partyPurchases) {
      const purchaseInstant = new Date(`${String(purchase.invoice_date).replace(' ', 'T')}Z`);
      purchaseInstant.setUTCMinutes(purchaseInstant.getUTCMinutes() + IST_MINUTES);
      const purchaseDate = dateOnly(purchaseInstant);
      if (purchaseDate < period.from || purchaseDate > period.to) continue;
      const amount = Number(purchase.total_paise);
      const debitNoteApplied = purchaseNoteApplied.get(purchase.purchase_id) ?? 0;
      const paid = purchase.payment_mode === 'credit' ? amount - debitNoteApplied - purchase.remaining : amount;
      const outstanding = purchase.payment_mode === 'credit' ? purchase.remaining : 0;
      resultPurchases.push({
        purchase_id: purchase.purchase_id,
        supplier_inv_no: purchase.supplier_inv_no,
        party_id: party.id,
        party_name: party.name,
        supplier_name: purchase.supplier_name,
        purchase_date: purchaseDate,
        payment_mode: purchase.payment_mode,
        amount_paise: amount,
        debit_note_paise: debitNoteApplied,
        paid_paise: paid,
        outstanding_paise: outstanding,
        status: outstanding === 0
          ? (debitNoteApplied === amount && paid === 0 ? 'credited' : 'paid')
          : paid > 0 ? 'partial' : debitNoteApplied > 0 ? 'partial_credit' : 'unpaid',
      });
    }
    for (const txn of partyTxns) {
      const txnInstant = new Date(`${String(txn.txn_date).replace(' ', 'T')}Z`);
      txnInstant.setUTCMinutes(txnInstant.getUTCMinutes() + IST_MINUTES);
      const txnDate = dateOnly(txnInstant);
      if (txnDate < period.from || txnDate > period.to) continue;
      const amount = Number(txn.amount_paise);
      const used = txn.kind === 'receipt'
        ? (receiptUsage.get(txn.id) ?? 0)
        : txn.kind === 'payment' ? (paymentUsage.get(txn.id) ?? 0) : amount;
      const unused = amount - used;
      resultTransactions.push({
        transaction_id: txn.id,
        client_ref: txn.client_ref,
        voucher_ref: txn.voucher_ref,
        payment_in_no: txn.payment_in_no ?? null,
        allocation_mode: txn.allocation_mode ?? 'fifo',
        allocations: allocationsByTransaction.get(txn.client_ref) ?? [],
        party_id: party.id,
        party_name: txn.party_name,
        party_type: txn.party_type,
        kind: txn.kind,
        mode: txn.mode,
        ...(txn.settlement_kind === 'split' ? { settlements: settlementsByTransaction.get(txn.client_ref) ?? [] } : {}),
        transaction_date: txnDate,
        narration: txn.narration,
        amount_paise: amount,
        discount_paise: Number(txn.discount_paise ?? 0),
        cash_amount_paise: amount - Number(txn.discount_paise ?? 0),
        used_paise: used,
        unused_paise: unused,
        status: unused === 0 ? 'used' : used === 0 ? 'unused' : 'partially_used',
      });
    }
  }
  result.sort((a, b) => a.invoice_date.localeCompare(b.invoice_date) || a.sale_ref.localeCompare(b.sale_ref));
  resultPurchases.sort((a, b) => a.purchase_date.localeCompare(b.purchase_date) || a.purchase_id - b.purchase_id);
  resultTransactions.sort((a, b) => a.transaction_date.localeCompare(b.transaction_date) || a.transaction_id - b.transaction_id);
  return {
    from: period.from, to: period.to, as_of: asOf, timezone: period.timezone,
    invoices: result,
    all_time_open_invoices: {
      total_outstanding_paise: allTimeOutstandingPaise,
      invoices: allTimeOpenInvoices,
      has_more: allTimeOpenInvoiceCount > 5,
    },
    purchases: resultPurchases, transactions: resultTransactions,
  };
}

export async function reportSalesRegister(db, options = {}) {
  const period = await reportPeriod(db, options);
  const saleCompany = options.companyId == null ? '' : ' AND s.company_id = ?';
  const creditCompany = options.companyId == null ? '' : ' AND cn.company_id = ?';
  const partyFields = options.companyId == null
    ? 'NULL AS party_id, NULL AS party_name'
    : 's.party_id, p.name AS party_name';
  const salePartyJoin = options.companyId == null
    ? ''
    : ' LEFT JOIN parties p ON p.id = s.party_id AND p.company_id = s.company_id';
  const creditPartyJoins = options.companyId == null
    ? ''
    : ` LEFT JOIN sales s ON s.client_ref = cn.sale_ref AND s.company_id = cn.company_id
        LEFT JOIN parties p ON p.id = s.party_id AND p.company_id = s.company_id`;
  const binds = options.companyId == null
    ? [period.from_utc, period.to_exclusive_utc, period.from_utc, period.to_exclusive_utc]
    : [period.from_utc, period.to_exclusive_utc, options.companyId,
       period.from_utc, period.to_exclusive_utc, options.companyId];
  const { results } = await db.prepare(
    `SELECT 'sale' AS document_type, s.sold_at AS document_date,
            s.client_ref AS document_ref, s.invoice_no AS document_no,
            s.client_ref AS sale_ref, NULL AS original_invoice_no,
            NULL AS original_invoice_date, s.place_of_supply, s.customer_gstin,
            NULL AS registration, NULL AS customer_registered, NULL AS gstr1_table,
            s.taxable_paise, s.cgst_paise, s.sgst_paise, s.igst_paise,
            s.round_off_paise, s.total_paise, s.cogs_paise,
            s.payment_mode, ${partyFields}, NULL AS refund_mode, 1 AS tax_adjusted
       FROM sales s${salePartyJoin}
       WHERE s.sold_at >= ? AND s.sold_at < ?${saleCompany}
      UNION ALL
     SELECT 'credit_note', cn.note_date, cn.client_ref, cn.note_no,
            cn.sale_ref, cn.original_invoice_no, cn.original_invoice_date,
            cn.place_of_supply, cn.customer_gstin,
            cn.registration, cn.customer_registered, cn.gstr1_table,
            -cn.taxable_paise, -cn.cgst_paise, -cn.sgst_paise, -cn.igst_paise,
            -cn.round_off_paise, -cn.total_paise, -cn.cogs_reversed_paise,
            cn.refund_mode, ${partyFields}, cn.refund_mode, cn.tax_adjusted
       FROM credit_notes cn${creditPartyJoins}
       WHERE cn.note_date >= ? AND cn.note_date < ?${creditCompany}
      ORDER BY document_date, document_type, document_ref`
   ).bind(...binds).all();
  // Sales have no registration/GSTR bucket snapshot in migrations 0001–0005.
  // Leave those fields unknown rather than deriving history from live settings.
  const documents = results.map(row => ({
    ...row,
    taxable_paise: money(row.taxable_paise),
    cgst_paise: money(row.cgst_paise),
    sgst_paise: money(row.sgst_paise),
    igst_paise: money(row.igst_paise),
    round_off_paise: money(row.round_off_paise),
    total_paise: money(row.total_paise),
    cogs_paise: money(row.cogs_paise),
    gst_return_taxable_paise: row.tax_adjusted === 1 ? money(row.taxable_paise) : 0,
    gst_return_cgst_paise: row.tax_adjusted === 1 ? money(row.cgst_paise) : 0,
    gst_return_sgst_paise: row.tax_adjusted === 1 ? money(row.sgst_paise) : 0,
    gst_return_igst_paise: row.tax_adjusted === 1 ? money(row.igst_paise) : 0,
    gst_not_recoverable_paise: row.document_type === 'credit_note' && row.tax_adjusted === 0
      ? -money(row.cgst_paise) - money(row.sgst_paise) - money(row.igst_paise) : 0,
  }));
  return {
    ...reportMeta(period),
    documents,
    count: documents.length,
    totals: {
      taxable_paise: sum(documents, 'taxable_paise'),
      cgst_paise: sum(documents, 'cgst_paise'),
      sgst_paise: sum(documents, 'sgst_paise'),
      igst_paise: sum(documents, 'igst_paise'),
      total_paise: sum(documents, 'total_paise'),
      cogs_paise: sum(documents, 'cogs_paise'),
      round_off_paise: sum(documents, 'round_off_paise'),
      gst_not_recoverable_paise: sum(documents, 'gst_not_recoverable_paise'),
      gst_return_taxable_paise: sum(documents, 'gst_return_taxable_paise'),
      gst_return_cgst_paise: sum(documents, 'gst_return_cgst_paise'),
      gst_return_sgst_paise: sum(documents, 'gst_return_sgst_paise'),
      gst_return_igst_paise: sum(documents, 'gst_return_igst_paise'),
    },
    credit_notes: { available: true },
  };
}

/**
 * Per-document goods gross profit from frozen sales/credit-note lines and
 * recorded FIFO allocations. Service revenue is deliberately excluded because
 * this schema has no line-level labour/overhead cost allocation.
 */
export async function reportBillWiseProfit(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) throw new Error('company scope is required for bill-wise profit');
  const period = await reportPeriod(db, options);
  const { results } = await db.prepare(
    `SELECT docs.* FROM (
       SELECT 'sale' AS document_type, s.sold_at AS document_date,
              s.client_ref AS document_ref, s.invoice_no AS document_no,
              NULL AS original_invoice_no, p.name AS party_name,
              COALESCE(lines.goods_line_count, 0) AS goods_line_count,
              CASE WHEN COALESCE(lines.goods_line_count, 0) > 0 THEN lines.goods_taxable_paise ELSE NULL END AS goods_taxable_paise,
              CASE WHEN COALESCE(lines.goods_line_count, 0) > 0 THEN lines.cogs_paise ELSE NULL END AS cogs_paise
         FROM sales s
         LEFT JOIN parties p ON p.id = s.party_id AND p.company_id = s.company_id
         LEFT JOIN (
           SELECT sl.company_id, sl.sale_ref,
                  SUM(CASE WHEN sl.kind IN ('good', 'goods') THEN 1 ELSE 0 END) AS goods_line_count,
                  SUM(CASE WHEN sl.kind IN ('good', 'goods') THEN sl.taxable_paise ELSE 0 END) AS goods_taxable_paise,
                  SUM(CASE WHEN sl.kind IN ('good', 'goods') THEN sl.cogs_paise ELSE 0 END) AS cogs_paise
             FROM sale_lines sl
            GROUP BY sl.company_id, sl.sale_ref
         ) lines ON lines.company_id = s.company_id AND lines.sale_ref = s.client_ref
        WHERE s.company_id = ? AND s.sold_at >= ? AND s.sold_at < ?
       UNION ALL
       SELECT 'credit_note', cn.note_date, cn.client_ref, cn.note_no,
              cn.original_invoice_no, p.name,
              COALESCE(lines.goods_line_count, 0),
              CASE WHEN COALESCE(lines.goods_line_count, 0) > 0 THEN -lines.goods_taxable_paise ELSE NULL END,
              CASE WHEN COALESCE(lines.goods_line_count, 0) > 0 THEN -lines.cogs_reversed_paise ELSE NULL END
         FROM credit_notes cn
         JOIN sales s ON s.company_id = cn.company_id AND s.client_ref = cn.sale_ref
         LEFT JOIN parties p ON p.id = s.party_id AND p.company_id = s.company_id
         LEFT JOIN (
           SELECT company_id, note_ref,
                  SUM(CASE WHEN kind IN ('good', 'goods') THEN 1 ELSE 0 END) AS goods_line_count,
                  SUM(CASE WHEN kind IN ('good', 'goods') THEN taxable_paise ELSE 0 END) AS goods_taxable_paise,
                  SUM(CASE WHEN kind IN ('good', 'goods') THEN cogs_reversed_paise ELSE 0 END) AS cogs_reversed_paise
             FROM credit_note_lines
            GROUP BY company_id, note_ref
         ) lines ON lines.company_id = cn.company_id AND lines.note_ref = cn.client_ref
        WHERE cn.company_id = ? AND cn.note_date >= ? AND cn.note_date < ?
     ) docs
     ORDER BY document_date, document_type, document_ref`
  ).bind(companyId, period.from_utc, period.to_exclusive_utc,
    companyId, period.from_utc, period.to_exclusive_utc).all();

  const safe = value => {
    const amount = Number(value ?? 0);
    if (!Number.isSafeInteger(amount)) throw new Error('bill-wise profit amount exceeds safe paise range');
    return amount;
  };
  const safeCount = value => {
    const count = Number(value ?? 0);
    if (!Number.isSafeInteger(count) || count < 0) throw new Error('bill-wise profit count is invalid');
    return count;
  };
  const documents = results.map(row => {
    const goodsLineCount = safeCount(row.goods_line_count);
    if (goodsLineCount === 0) return {
      ...row, goods_line_count: 0, goods_taxable_paise: null, cogs_paise: null, gross_profit_paise: null,
    };
    const goodsTaxablePaise = safe(row.goods_taxable_paise);
    const cogsPaise = safe(row.cogs_paise);
    return {
      ...row, goods_line_count: goodsLineCount, goods_taxable_paise: goodsTaxablePaise,
      cogs_paise: cogsPaise, gross_profit_paise: safe(goodsTaxablePaise - cogsPaise),
    };
  });
  const grossProfit = documents.reduce((total, row) => safe(total + (row.gross_profit_paise ?? 0)), 0);
  const includedCount = documents.filter(row => row.gross_profit_paise !== null).length;
  return {
    ...reportMeta(period),
    documents,
    count: documents.length,
    totals: {
      gross_profit_paise: grossProfit,
      included_document_count: includedCount,
      unavailable_document_count: documents.length - includedCount,
    },
  };
}

/**
 * Read-only sales-side GST rate summary from saved invoice lines. Tax-adjusted
 * credit notes reduce the rate on their issue date; unadjusted notes are not
 * treated as tax reversals. This is a management report, not a filing payload.
 */
export async function reportGstRateSummary(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) throw new Error('company scope is required for GST rate summary');
  const period = await reportPeriod(db, options);
  const { results } = await db.prepare(
    `SELECT rate_rows.gst_rate_bps AS rate_bps,
            SUM(rate_rows.taxable_paise) AS taxable_paise,
            SUM(rate_rows.cgst_paise) AS cgst_paise,
            SUM(rate_rows.sgst_paise) AS sgst_paise,
            SUM(rate_rows.igst_paise) AS igst_paise,
            SUM(rate_rows.sale_count) AS sale_count,
            SUM(rate_rows.credit_note_count) AS credit_note_count
       FROM (
         SELECT sl.gst_rate_bps, SUM(sl.taxable_paise) AS taxable_paise,
                SUM(sl.cgst_paise) AS cgst_paise, SUM(sl.sgst_paise) AS sgst_paise,
                SUM(sl.igst_paise) AS igst_paise, 1 AS sale_count, 0 AS credit_note_count
           FROM sales s
           JOIN sale_lines sl ON sl.company_id = s.company_id AND sl.sale_ref = s.client_ref
          WHERE s.company_id = ? AND s.sold_at >= ? AND s.sold_at < ?
          GROUP BY s.client_ref, sl.gst_rate_bps
         UNION ALL
         SELECT cnl.gst_rate_bps, -SUM(cnl.taxable_paise),
                -SUM(cnl.cgst_paise), -SUM(cnl.sgst_paise), -SUM(cnl.igst_paise),
                0, 1
           FROM credit_notes cn
           JOIN credit_note_lines cnl ON cnl.company_id = cn.company_id AND cnl.note_ref = cn.client_ref
          WHERE cn.company_id = ? AND cn.note_date >= ? AND cn.note_date < ? AND cn.tax_adjusted = 1
          GROUP BY cn.client_ref, cnl.gst_rate_bps
       ) rate_rows
      GROUP BY rate_rows.gst_rate_bps
      ORDER BY rate_rows.gst_rate_bps`
  ).bind(companyId, period.from_utc, period.to_exclusive_utc,
    companyId, period.from_utc, period.to_exclusive_utc).all();

  const safeInteger = (value, name, { nonNegative = false } = {}) => {
    const number = Number(value ?? 0);
    if (!Number.isSafeInteger(number) || (nonNegative && number < 0)) {
      throw new Error(`GST rate summary ${name} is outside the safe integer range`);
    }
    return number;
  };
  const safeAdd = (left, right, name) => safeInteger(left + right, name);
  const rates = results.map(row => {
    const rateBps = safeInteger(row.rate_bps, 'rate', { nonNegative: true });
    const taxable = safeInteger(row.taxable_paise, 'taxable paise');
    const cgst = safeInteger(row.cgst_paise, 'CGST paise');
    const sgst = safeInteger(row.sgst_paise, 'SGST paise');
    const igst = safeInteger(row.igst_paise, 'IGST paise');
    return {
      rate_bps: rateBps,
      taxable_paise: taxable,
      cgst_paise: cgst,
      sgst_paise: sgst,
      igst_paise: igst,
      total_tax_paise: safeAdd(safeAdd(cgst, sgst, 'tax paise'), igst, 'tax paise'),
      sale_count: safeInteger(row.sale_count, 'sale count', { nonNegative: true }),
      credit_note_count: safeInteger(row.credit_note_count, 'credit note count', { nonNegative: true }),
    };
  });
  const totals = rates.reduce((sum, row) => ({
    taxable_paise: safeAdd(sum.taxable_paise, row.taxable_paise, 'taxable total'),
    cgst_paise: safeAdd(sum.cgst_paise, row.cgst_paise, 'CGST total'),
    sgst_paise: safeAdd(sum.sgst_paise, row.sgst_paise, 'SGST total'),
    igst_paise: safeAdd(sum.igst_paise, row.igst_paise, 'IGST total'),
    total_tax_paise: safeAdd(sum.total_tax_paise, row.total_tax_paise, 'tax total'),
    sale_count: safeAdd(sum.sale_count, row.sale_count, 'sale count'),
    credit_note_count: safeAdd(sum.credit_note_count, row.credit_note_count, 'credit note count'),
  }), {
    taxable_paise: 0, cgst_paise: 0, sgst_paise: 0, igst_paise: 0,
    total_tax_paise: 0, sale_count: 0, credit_note_count: 0,
  });
  return {
    ...reportMeta(period),
    scope: 'sales_and_tax_adjusted_credit_notes',
    rates,
    totals,
  };
}

/**
 * Read-only GST transaction listing from saved document headers. Values are
 * shown as recorded, including note eligibility flags; this is not a GST
 * return calculation or filing payload.
 */
export async function reportGstTransactionRegister(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) {
    throw new Error('company scope is required for GST transactions');
  }
  const period = await reportPeriod(db, options);
  const limit = options.limit ?? 100;
  const offset = options.offset ?? 0;
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    throw new Error('limit must be an integer from 1 to 500');
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    throw new Error('offset must be a non-negative safe integer');
  }
  const { results } = await db.prepare(
    `SELECT * FROM (
       SELECT 'sale' AS document_type, s.sold_at AS document_date,
              s.client_ref AS document_ref, s.invoice_no AS document_no,
              p.name AS counterparty_name, s.customer_gstin AS counterparty_gstin,
              s.place_of_supply, s.taxable_paise, s.cgst_paise, s.sgst_paise,
              s.igst_paise, s.total_paise, NULL AS tax_adjusted,
              NULL AS input_tax_creditable
         FROM sales s
         LEFT JOIN parties p ON p.id = s.party_id AND p.company_id = s.company_id
        WHERE s.company_id = ? AND s.sold_at >= ? AND s.sold_at < ?
       UNION ALL
       SELECT 'purchase', p.invoice_date, CAST(p.id AS TEXT), p.supplier_inv_no,
              p.supplier_name, p.supplier_gstin, p.supplier_state, p.taxable_paise,
              p.cgst_paise, p.sgst_paise, p.igst_paise, p.total_paise,
              NULL, p.input_tax_creditable
         FROM purchases p
        WHERE p.company_id = ? AND p.invoice_date >= ? AND p.invoice_date < ?
       UNION ALL
       SELECT 'credit_note', cn.note_date, cn.client_ref, cn.note_no,
              party.name, cn.customer_gstin, cn.place_of_supply,
              cn.taxable_paise, cn.cgst_paise, cn.sgst_paise, cn.igst_paise,
              cn.total_paise, cn.tax_adjusted, NULL
         FROM credit_notes cn
         LEFT JOIN sales s ON s.client_ref = cn.sale_ref AND s.company_id = cn.company_id
         LEFT JOIN parties party ON party.id = s.party_id AND party.company_id = s.company_id
        WHERE cn.company_id = ? AND cn.note_date >= ? AND cn.note_date < ?
       UNION ALL
       SELECT 'debit_note', dn.note_date, dn.client_ref, dn.note_no,
              dn.original_supplier_name, dn.original_supplier_gstin,
              dn.supplier_state, dn.taxable_paise, dn.cgst_paise,
              dn.sgst_paise, dn.igst_paise, dn.total_paise,
              NULL, dn.input_tax_creditable
         FROM purchase_debit_notes dn
        WHERE dn.company_id = ? AND dn.note_date >= ? AND dn.note_date < ?
     ) documents
     ORDER BY document_date DESC, document_type, document_ref DESC
     LIMIT ? OFFSET ?`
  ).bind(
    companyId, period.from_utc, period.to_exclusive_utc,
    companyId, period.from_utc, period.to_exclusive_utc,
    companyId, period.from_utc, period.to_exclusive_utc,
    companyId, period.from_utc, period.to_exclusive_utc,
    limit + 1, offset,
  ).all();
  const safeAmount = (value, field) => {
    const amount = Number(value ?? 0);
    if (!Number.isSafeInteger(amount) || amount < 0) {
      throw new Error(`GST transaction ${field} is outside the safe integer paise range`);
    }
    return amount;
  };
  return {
    ...reportMeta(period),
    transactions: results.slice(0, limit).map(row => ({
      ...row,
      taxable_paise: safeAmount(row.taxable_paise, 'taxable amount'),
      cgst_paise: safeAmount(row.cgst_paise, 'CGST amount'),
      sgst_paise: safeAmount(row.sgst_paise, 'SGST amount'),
      igst_paise: safeAmount(row.igst_paise, 'IGST amount'),
      total_paise: safeAmount(row.total_paise, 'document total'),
      tax_adjusted: row.tax_adjusted == null ? null : Number(row.tax_adjusted),
      input_tax_creditable: row.input_tax_creditable == null ? null : Number(row.input_tax_creditable),
    })),
    limit,
    offset,
    has_more: results.length > limit,
    notice: 'Saved document values only; not a GST return or filing calculation.',
  };
}

/** Company-scoped, server-aggregated net sales by India business day.
 * Credit notes reduce the day they were issued. Amounts remain integer paise
 * and clients only format/render the returned series. */
export async function reportSalesTrend(db, options = {}) {
  const period = await reportPeriod(db, options);
  const spanDays = (Date.parse(`${period.to}T00:00:00Z`) - Date.parse(`${period.from}T00:00:00Z`)) / 86_400_000 + 1;
  if (!Number.isInteger(spanDays) || spanDays > 366) {
    throw new InvalidReportPeriod('sales trend range cannot exceed 366 days');
  }
  const saleCompany = options.companyId == null ? '' : ' AND company_id = ?';
  const noteCompany = options.companyId == null ? '' : ' AND company_id = ?';
  const binds = options.companyId == null
    ? [period.from_utc, period.to_exclusive_utc, period.from, period.to_exclusive]
    : [period.from_utc, period.to_exclusive_utc, options.companyId,
       period.from, period.to_exclusive, options.companyId];
  const { results } = await db.prepare(
    `WITH documents AS (
       SELECT date(sold_at, '+330 minutes') AS business_date, total_paise AS amount_paise FROM sales
        WHERE sold_at >= ? AND sold_at < ?${saleCompany}
       UNION ALL
       SELECT substr(note_date, 1, 10) AS business_date, -total_paise AS amount_paise FROM credit_notes
        WHERE note_date >= ? AND note_date < ?${noteCompany}
     )
     SELECT business_date, COALESCE(SUM(amount_paise), 0) AS total_paise,
            COUNT(*) AS document_count
       FROM documents
      GROUP BY business_date
      ORDER BY business_date`
  ).bind(...binds).all();

  const byDate = new Map(results.map(row => [row.business_date, {
    date: row.business_date,
    total_paise: Number(row.total_paise),
    document_count: row.document_count,
  }]));
  if ([...byDate.values()].some(day => !Number.isSafeInteger(day.total_paise))) {
    throw new Error('sales trend total exceeds the safe paise range');
  }
  const days = [];
  const cursor = new Date(`${period.from}T00:00:00Z`);
  const end = new Date(`${period.to}T00:00:00Z`);
  while (cursor <= end) {
    const date = dateOnly(cursor);
    days.push(byDate.get(date) ?? { date, total_paise: 0, document_count: 0 });
    cursor.setUTCDate(cursor.getUTCDate() + 1);
  }
  const totalPaise = days.reduce((total, day) => total + BigInt(day.total_paise), 0n);
  if (totalPaise > BigInt(Number.MAX_SAFE_INTEGER) || totalPaise < BigInt(Number.MIN_SAFE_INTEGER)) {
    throw new Error('sales trend period total exceeds the safe paise range');
  }
  return {
    ...reportMeta(period),
    days,
    total_paise: Number(totalPaise),
    document_count: days.reduce((total, day) => total + day.document_count, 0),
  };
}

export async function reportPurchaseRegister(db, options = {}) {
  const period = await reportPeriod(db, options);
  const companyWhere = options.companyId == null ? '' : ' AND p.company_id = ?';
  const lotCompanyWhere = options.companyId == null ? '' : ' AND l.company_id = ?';
  const binds = options.companyId == null
    ? [period.from_utc, period.to_exclusive_utc]
    : [options.companyId, period.from_utc, period.to_exclusive_utc, options.companyId];
  const { results } = await db.prepare(
    `SELECT p.id AS purchase_id, p.invoice_date, p.supplier_name,
            p.supplier_gstin, p.supplier_inv_no, p.payment_mode,
            p.taxable_paise, p.cgst_paise, p.sgst_paise, p.igst_paise,
            p.total_paise,
            COALESCE(SUM(l.cost_in_paise), 0) AS stock_added_paise,
            COALESCE(SUM(pl.qty), 0) AS quantity_received
       FROM purchases p
       LEFT JOIN purchase_lines pl ON pl.purchase_id = p.id
       LEFT JOIN (
         SELECT l.purchase_line_id, SUM(l.cost_in_paise) AS cost_in_paise
           FROM stock_lots l
           WHERE NOT EXISTS (
             SELECT 1 FROM return_allocations ra WHERE ra.lot_id = l.id AND ra.mode = 'new_lot'
           )${lotCompanyWhere}
          GROUP BY l.purchase_line_id
       ) l ON l.purchase_line_id = pl.id
       WHERE p.invoice_date >= ? AND p.invoice_date < ?${companyWhere}
      GROUP BY p.id
      ORDER BY p.invoice_date, p.id`
   ).bind(...binds).all();
  const purchases = results.map(row => Object.fromEntries(
    Object.entries(row).map(([key, value]) => [key, key.endsWith('_paise') || key === 'quantity_received' ? money(value) : value])
  ));
  return { ...reportMeta(period), purchases, count: purchases.length,
    totals: {
      taxable_paise: sum(purchases, 'taxable_paise'), cgst_paise: sum(purchases, 'cgst_paise'),
      sgst_paise: sum(purchases, 'sgst_paise'), igst_paise: sum(purchases, 'igst_paise'),
      total_paise: sum(purchases, 'total_paise'), stock_added_paise: sum(purchases, 'stock_added_paise'),
    },
    purchase_returns: { available: false, todo: 'Add supplier debit notes when that feature is implemented.' },
  };
}

/**
 * Read-only sales and purchase totals grouped only by saved party links.
 * Unlinked historical documents remain in explicit unlinked buckets; supplier
 * names are never matched to party masters at report time.
 */
export async function reportPartyTradeSummary(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) {
    throw new Error('company scope is required for party trade reports');
  }
  const period = await reportPeriod(db, options);
  const salesResult = await db.prepare(`
    WITH documents AS (
      SELECT s.party_id, s.total_paise AS gross_paise, 0 AS returns_paise,
             1 AS document_count, 0 AS return_count
        FROM sales s
       WHERE s.company_id = ? AND s.sold_at >= ? AND s.sold_at < ?
      UNION ALL
      SELECT s.party_id, 0 AS gross_paise, cn.total_paise AS returns_paise,
             0 AS document_count, 1 AS return_count
        FROM credit_notes cn
        JOIN sales s ON s.client_ref = cn.sale_ref AND s.company_id = cn.company_id
       WHERE cn.company_id = ? AND cn.note_date >= ? AND cn.note_date < ?
    )
    SELECT d.party_id, p.name AS party_name,
           pg.id AS party_group_id, pg.name AS party_group_name,
           COALESCE(SUM(d.gross_paise), 0) AS gross_paise,
           COALESCE(SUM(d.returns_paise), 0) AS returns_paise,
           COALESCE(SUM(d.document_count), 0) AS document_count,
           COALESCE(SUM(d.return_count), 0) AS return_count
      FROM documents d
      LEFT JOIN parties p ON p.id = d.party_id AND p.company_id = ?
      LEFT JOIN party_groups pg ON pg.id = p.group_id AND pg.company_id = p.company_id
     GROUP BY d.party_id, p.name, pg.id, pg.name
     ORDER BY (SUM(d.gross_paise) - SUM(d.returns_paise)) DESC,
              p.name COLLATE NOCASE, d.party_id
  `).bind(
    companyId, period.from_utc, period.to_exclusive_utc,
    companyId, period.from_utc, period.to_exclusive_utc, companyId,
  ).all();
  const purchaseResult = await db.prepare(`
    WITH documents AS (
      SELECT p.party_id, p.total_paise AS gross_paise, 0 AS returns_paise,
             1 AS document_count, 0 AS return_count
        FROM purchases p
       WHERE p.company_id = ? AND p.invoice_date >= ? AND p.invoice_date < ?
      UNION ALL
      SELECT p.party_id, 0 AS gross_paise, dn.total_paise AS returns_paise,
             0 AS document_count, 1 AS return_count
        FROM purchase_debit_notes dn
        JOIN purchases p ON p.id = dn.purchase_id AND p.company_id = dn.company_id
       WHERE dn.company_id = ? AND dn.note_date >= ? AND dn.note_date < ?
    )
    SELECT d.party_id, p.name AS party_name,
           pg.id AS party_group_id, pg.name AS party_group_name,
           COALESCE(SUM(d.gross_paise), 0) AS gross_paise,
           COALESCE(SUM(d.returns_paise), 0) AS returns_paise,
           COALESCE(SUM(d.document_count), 0) AS document_count,
           COALESCE(SUM(d.return_count), 0) AS return_count
      FROM documents d
      LEFT JOIN parties p ON p.id = d.party_id AND p.company_id = ?
      LEFT JOIN party_groups pg ON pg.id = p.group_id AND pg.company_id = p.company_id
     GROUP BY d.party_id, p.name, pg.id, pg.name
     ORDER BY (SUM(d.gross_paise) - SUM(d.returns_paise)) DESC,
              p.name COLLATE NOCASE, d.party_id
  `).bind(
    companyId, period.from_utc, period.to_exclusive_utc,
    companyId, period.from_utc, period.to_exclusive_utc, companyId,
  ).all();

  const safePaise = value => {
    const amount = Number(value ?? 0);
    if (!Number.isSafeInteger(amount)) throw new Error('party trade report amount exceeds safe paise range');
    return amount;
  };
  const safeCount = value => {
    const count = Number(value ?? 0);
    if (!Number.isSafeInteger(count) || count < 0) throw new Error('party trade report count is invalid');
    return count;
  };
  const rows = results => results.map(row => {
    const grossPaise = safePaise(row.gross_paise);
    const returnsPaise = safePaise(row.returns_paise);
    const netPaise = safePaise(grossPaise - returnsPaise);
    return {
      party_id: row.party_id == null ? null : safeCount(row.party_id),
      party_name: row.party_name ?? null,
      party_group_id: row.party_group_id == null ? null : safeCount(row.party_group_id),
      party_group_name: row.party_group_name ?? null,
      gross_paise: grossPaise,
      returns_paise: returnsPaise,
      net_paise: netPaise,
      document_count: safeCount(row.document_count),
      return_count: safeCount(row.return_count),
    };
  });
  const totals = entries => {
    const sumSafe = key => entries.reduce((sum, entry) => safePaise(sum + entry[key]), 0);
    return {
      gross_paise: sumSafe('gross_paise'),
      returns_paise: sumSafe('returns_paise'),
      net_paise: sumSafe('net_paise'),
      document_count: entries.reduce((sum, entry) => safeCount(sum + entry.document_count), 0),
      return_count: entries.reduce((sum, entry) => safeCount(sum + entry.return_count), 0),
    };
  };
  const sales = rows(salesResult.results);
  const purchases = rows(purchaseResult.results);
  const groups = entries => {
    const grouped = new Map();
    for (const entry of entries) {
      const key = entry.party_group_id == null ? 'none' : String(entry.party_group_id);
      let group = grouped.get(key);
      if (!group) {
        group = { party_group_id: entry.party_group_id, party_group_name: entry.party_group_name,
          gross_paise: 0, returns_paise: 0, net_paise: 0, document_count: 0, return_count: 0 };
        grouped.set(key, group);
      }
      for (const field of ['gross_paise', 'returns_paise', 'net_paise']) group[field] = safePaise(group[field] + entry[field]);
      for (const field of ['document_count', 'return_count']) group[field] = safeCount(group[field] + entry[field]);
    }
    return [...grouped.values()].sort((a,b) => (b.net_paise-a.net_paise) || (a.party_group_name ?? '').localeCompare(b.party_group_name ?? ''));
  };
  return {
    ...reportMeta(period),
    sales: { parties: sales, groups: groups(sales), totals: totals(sales) },
    purchases: { parties: purchases, groups: groups(purchases), totals: totals(purchases) },
  };
}

/**
 * Party profitability from saved invoice taxable values and posted FIFO COGS.
 * Returns follow their note dates. This is gross margin, not net P&L or allocation of overhead.
 */
export async function reportPartyProfitability(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) throw new Error('company scope is required for party profitability');
  const period = await reportPeriod(db, options);
  const sales = await db.prepare('SELECT s.party_id, pt.name AS party_name, COALESCE(SUM(sl.taxable_paise), 0) AS revenue_paise, COALESCE(SUM(ca.cost_paise), 0) AS cogs_paise, COUNT(DISTINCT s.client_ref) AS invoice_count FROM sales s JOIN sale_lines sl ON sl.sale_ref = s.client_ref AND sl.company_id = s.company_id LEFT JOIN (SELECT sale_line_id, SUM(cost_paise) AS cost_paise FROM cogs_allocations GROUP BY sale_line_id) ca ON ca.sale_line_id = sl.id LEFT JOIN parties pt ON pt.id = s.party_id AND pt.company_id = s.company_id WHERE s.company_id = ? AND s.sold_at >= ? AND s.sold_at < ? GROUP BY s.party_id, pt.name ORDER BY SUM(sl.taxable_paise) DESC, pt.name COLLATE NOCASE, s.party_id').bind(companyId, period.from_utc, period.to_exclusive_utc).all();
  const returns = await db.prepare('SELECT s.party_id, pt.name AS party_name, COALESCE(SUM(cnl.taxable_paise), 0) AS returned_revenue_paise, COALESCE(SUM(cnl.cogs_reversed_paise), 0) AS cogs_reversed_paise, COUNT(DISTINCT cn.client_ref) AS credit_note_count FROM credit_notes cn JOIN sales s ON s.client_ref = cn.sale_ref AND s.company_id = cn.company_id JOIN credit_note_lines cnl ON cnl.note_ref = cn.client_ref LEFT JOIN parties pt ON pt.id = s.party_id AND pt.company_id = s.company_id WHERE cn.company_id = ? AND cn.note_date >= ? AND cn.note_date < ? GROUP BY s.party_id, pt.name').bind(companyId, period.from_utc, period.to_exclusive_utc).all();
  const trade = await reportPartyTradeSummary(db, { ...options, companyId });
  const safe = value => { const amount = Number(value ?? 0); if (!Number.isSafeInteger(amount)) throw new Error('party profitability amount exceeds safe paise range'); return amount; };
  const safeCount = value => { const count = Number(value ?? 0); if (!Number.isSafeInteger(count) || count < 0) throw new Error('party profitability count is invalid'); return count; };
  const grouped = new Map();
  const entry = (id, name) => { const key = id == null ? 'none' : String(id); if (!grouped.has(key)) grouped.set(key, { party_id: id == null ? null : safeCount(id), party_name: name ?? null, revenue_paise: 0, returned_revenue_paise: 0, net_revenue_paise: 0, cogs_paise: 0, cogs_reversed_paise: 0, net_cogs_paise: 0, gross_profit_paise: 0, invoice_count: 0, credit_note_count: 0 }); return grouped.get(key); };
  for (const row of sales.results) { const r = entry(row.party_id, row.party_name); r.revenue_paise = safe(r.revenue_paise + safe(row.revenue_paise)); r.cogs_paise = safe(r.cogs_paise + safe(row.cogs_paise)); r.invoice_count = safeCount(r.invoice_count + safeCount(row.invoice_count)); }
  for (const row of returns.results) { const r = entry(row.party_id, row.party_name); r.returned_revenue_paise = safe(r.returned_revenue_paise + safe(row.returned_revenue_paise)); r.cogs_reversed_paise = safe(r.cogs_reversed_paise + safe(row.cogs_reversed_paise)); r.credit_note_count = safeCount(r.credit_note_count + safeCount(row.credit_note_count)); }
  const salesRows = [...grouped.values()].map(r => ({ ...r, net_revenue_paise: safe(r.revenue_paise - r.returned_revenue_paise), net_cogs_paise: safe(r.cogs_paise - r.cogs_reversed_paise), gross_profit_paise: safe((r.revenue_paise - r.returned_revenue_paise) - (r.cogs_paise - r.cogs_reversed_paise)) })).sort((a, b) => (a.gross_profit_paise === b.gross_profit_paise ? (a.party_name ?? '').localeCompare(b.party_name ?? '') : (a.gross_profit_paise < b.gross_profit_paise ? 1 : -1)));
  const sum = key => salesRows.reduce((total, r) => safe(total + r[key]), 0);
  return { ...reportMeta(period), sales: { parties: salesRows, totals: { revenue_paise: sum('revenue_paise'), returned_revenue_paise: sum('returned_revenue_paise'), net_revenue_paise: sum('net_revenue_paise'), cogs_paise: sum('cogs_paise'), cogs_reversed_paise: sum('cogs_reversed_paise'), net_cogs_paise: sum('net_cogs_paise'), gross_profit_paise: sum('gross_profit_paise') } }, purchases: trade.purchases };
}
/**
 * Item-wise sales, purchases and returns from the frozen document lines.
 * Amounts are the recorded taxable values; no current item price or tax rule
 * is reapplied. Gross profit uses posted FIFO COGS and recorded credit-note
 * COGS reversals, and is therefore a read-only projection of existing entries.
 */
export async function reportItemActivity(db, options = {}) {
  const period = await reportPeriod(db, options);
  const scoped = options.companyId == null;
  const { results: products } = await db.prepare(
    `SELECT id, name, category, kind FROM products${scoped ? '' : ' WHERE company_id = ?'} ORDER BY name, id`
  ).bind(...(scoped ? [] : [options.companyId])).all();

  async function rows(sql, dateBinds) {
    const { results } = await db.prepare(sql).bind(...dateBinds, ...(scoped ? [] : [options.companyId])).all();
    return results;
  }
  const sales = await rows(
    `SELECT sl.product_id, sl.qty, sl.taxable_paise,
            COALESCE(SUM(ca.cost_paise), 0) AS cogs_paise
       FROM sale_lines sl JOIN sales s ON s.client_ref = sl.sale_ref
       LEFT JOIN cogs_allocations ca ON ca.sale_line_id = sl.id
      WHERE s.sold_at >= ? AND s.sold_at < ?${scoped ? '' : ' AND s.company_id = ?'}
      GROUP BY sl.id`, [period.from_utc, period.to_exclusive_utc]);
  const salesReturns = await rows(
    `SELECT cnl.product_id, cnl.qty, cnl.taxable_paise, cnl.cogs_reversed_paise AS cogs_paise
       FROM credit_note_lines cnl JOIN credit_notes cn ON cn.client_ref = cnl.note_ref
      WHERE cn.note_date >= ? AND cn.note_date < ?${scoped ? '' : ' AND cn.company_id = ?'}`,
    [period.from_utc, period.to_exclusive_utc]);
  const purchases = await rows(
    `SELECT pl.product_id, pl.qty, pl.taxable_paise
       FROM purchase_lines pl JOIN purchases p ON p.id = pl.purchase_id
      WHERE p.invoice_date >= ? AND p.invoice_date < ?${scoped ? '' : ' AND p.company_id = ?'}`,
    [period.from_utc, period.to_exclusive_utc]);
  const purchaseReturns = await rows(
    `SELECT dnl.product_id, dnl.qty, dnl.taxable_paise
       FROM purchase_debit_note_lines dnl JOIN purchase_debit_notes dn ON dn.client_ref = dnl.note_ref
      WHERE dn.note_date >= ? AND dn.note_date < ?${scoped ? '' : ' AND dn.company_id = ?'}`,
    [period.from_utc, period.to_exclusive_utc]);

  const byId = new Map(products.map(product => [product.id, {
    product_id: product.id, name: product.name, category: product.category,
    kind: product.kind, sale_qty: 0, sales_return_qty: 0,
    sales_gross_paise: 0, sales_returns_paise: 0,
    cogs_paise: 0, cogs_reversed_paise: 0,
    purchase_qty: 0, purchase_return_qty: 0,
    purchases_gross_paise: 0, purchase_returns_paise: 0,
  }]));
  for (const row of sales) {
    const item = byId.get(row.product_id);
    if (!item) continue;
    item.sale_qty += money(row.qty);
    item.sales_gross_paise += money(row.taxable_paise);
    item.cogs_paise += money(row.cogs_paise);
  }
  for (const row of salesReturns) {
    const item = byId.get(row.product_id);
    if (!item) continue;
    item.sales_return_qty += money(row.qty);
    item.sales_returns_paise += money(row.taxable_paise);
    item.cogs_reversed_paise += money(row.cogs_paise);
  }
  for (const row of purchases) {
    const item = byId.get(row.product_id);
    if (!item) continue;
    item.purchase_qty += money(row.qty);
    item.purchases_gross_paise += money(row.taxable_paise);
  }
  for (const row of purchaseReturns) {
    const item = byId.get(row.product_id);
    if (!item) continue;
    item.purchase_return_qty += money(row.qty);
    item.purchase_returns_paise += money(row.taxable_paise);
  }

  const items = [...byId.values()]
    .filter(item => item.sale_qty || item.sales_return_qty || item.purchase_qty || item.purchase_return_qty ||
      item.sales_gross_paise || item.sales_returns_paise || item.purchases_gross_paise || item.purchase_returns_paise)
    .map(item => ({
      ...item,
      net_sales_qty: item.sale_qty - item.sales_return_qty,
      net_sales_paise: item.sales_gross_paise - item.sales_returns_paise,
      net_cogs_paise: item.cogs_paise - item.cogs_reversed_paise,
      gross_profit_paise: item.sales_gross_paise - item.sales_returns_paise - item.cogs_paise + item.cogs_reversed_paise,
      net_purchase_qty: item.purchase_qty - item.purchase_return_qty,
      net_purchase_paise: item.purchases_gross_paise - item.purchase_returns_paise,
    }));
  const fields = [
    'sale_qty', 'sales_return_qty', 'net_sales_qty', 'sales_gross_paise', 'sales_returns_paise',
    'net_sales_paise', 'cogs_paise', 'cogs_reversed_paise', 'net_cogs_paise', 'gross_profit_paise',
    'purchase_qty', 'purchase_return_qty', 'net_purchase_qty', 'purchases_gross_paise',
    'purchase_returns_paise', 'net_purchase_paise',
  ];
  return {
    ...reportMeta(period), items, count: items.length,
    totals: Object.fromEntries(fields.map(field => [field, sum(items, field)])),
  };
}

/** Item activity grouped by the stable party links saved on source documents. */
export async function reportItemPartyActivity(db, options = {}) {
  const period = await reportPeriod(db, options);
  const companyFilter = alias => options.companyId == null ? '' : ` AND ${alias}.company_id = ?`;
  const bindPeriod = options.companyId == null
    ? [period.from_utc, period.to_exclusive_utc]
    : [period.from_utc, period.to_exclusive_utc, options.companyId];
  const productFilter = alias => options.productId ? ` AND ${alias}.product_id = ?` : '';
  const bindProduct = options.productId ? [options.productId] : [];
  const partyFilter = alias => options.partyId == null ? '' : ` AND ${alias}.party_id = ?`;
  const bindParty = options.partyId == null ? [] : [options.partyId];
  const records = [];
  const queries = [
    [`SELECT sl.product_id, sl.name AS item_name, s.party_id,
             COALESCE(pt.name, 'Unattributed') AS party_name, 'sale' AS event,
             sl.qty, sl.taxable_paise AS amount_paise
        FROM sale_lines sl JOIN sales s ON s.client_ref = sl.sale_ref AND s.company_id = sl.company_id
        LEFT JOIN parties pt ON pt.id = s.party_id AND pt.company_id = s.company_id
       WHERE s.sold_at >= ? AND s.sold_at < ?${companyFilter('s')}${productFilter('sl')}${partyFilter('s')}`,
      [...bindPeriod, ...bindProduct, ...bindParty]],
    [`SELECT sl.product_id, sl.name AS item_name, s.party_id,
             COALESCE(pt.name, 'Unattributed') AS party_name, 'sale_return' AS event,
             cnl.qty, cnl.taxable_paise AS amount_paise
        FROM credit_note_lines cnl JOIN credit_notes cn ON cn.client_ref = cnl.note_ref
        JOIN sales s ON s.client_ref = cn.sale_ref AND s.company_id = cn.company_id
        JOIN sale_lines sl ON sl.id = cnl.sale_line_id AND sl.company_id = cn.company_id
        LEFT JOIN parties pt ON pt.id = s.party_id AND pt.company_id = s.company_id
       WHERE cn.note_date >= ? AND cn.note_date < ?${companyFilter('cn')}${productFilter('sl')}${partyFilter('s')}`,
      [...bindPeriod, ...bindProduct, ...bindParty]],
    [`SELECT pl.product_id, prod.name AS item_name, p.party_id,
             COALESCE(pt.name, 'Unattributed') AS party_name,
             'purchase' AS event, pl.qty, pl.taxable_paise AS amount_paise
        FROM purchase_lines pl JOIN purchases p ON p.id = pl.purchase_id
        JOIN products prod ON prod.id = pl.product_id AND prod.company_id = p.company_id
        LEFT JOIN parties pt ON pt.id = p.party_id AND pt.company_id = p.company_id
       WHERE p.invoice_date >= ? AND p.invoice_date < ?${companyFilter('p')}${productFilter('pl')}${partyFilter('p')}`,
      [...bindPeriod, ...bindProduct, ...bindParty]],
    [`SELECT dnl.product_id, dnl.name AS item_name, p.party_id,
             COALESCE(pt.name, 'Unattributed') AS party_name,
             'purchase_return' AS event, dnl.qty, dnl.taxable_paise AS amount_paise
        FROM purchase_debit_note_lines dnl JOIN purchase_debit_notes dn ON dn.client_ref = dnl.note_ref
        JOIN purchase_lines pl ON pl.id = dnl.purchase_line_id
        JOIN purchases p ON p.id = pl.purchase_id AND p.company_id = dn.company_id
        LEFT JOIN parties pt ON pt.id = p.party_id AND pt.company_id = p.company_id
       WHERE dn.note_date >= ? AND dn.note_date < ?${companyFilter('dn')}${productFilter('pl')}${partyFilter('p')}`,
      [...bindPeriod, ...bindProduct, ...bindParty]],
  ];
  for (const [sql, binds] of queries) {
    const { results } = await db.prepare(sql).bind(...binds).all();
    records.push(...results);
  }
  const groups = new Map();
  for (const row of records) {
    const key = `${row.product_id}\u0000${row.party_id ?? ''}`;
    const item = groups.get(key) ?? {
      product_id: row.product_id, item_name: row.item_name, party_id: row.party_id,
      party_name: row.party_name, sale_qty: 0, sales_return_qty: 0,
      sales_paise: 0, sales_returns_paise: 0, purchase_qty: 0,
      purchase_return_qty: 0, purchases_paise: 0, purchase_returns_paise: 0,
    };
    const sale = row.event === 'sale';
    const saleReturn = row.event === 'sale_return';
    const purchase = row.event === 'purchase';
    if (sale) { item.sale_qty += money(row.qty); item.sales_paise += money(row.amount_paise); }
    else if (saleReturn) { item.sales_return_qty += money(row.qty); item.sales_returns_paise += money(row.amount_paise); }
    else if (purchase) { item.purchase_qty += money(row.qty); item.purchases_paise += money(row.amount_paise); }
    else { item.purchase_return_qty += money(row.qty); item.purchase_returns_paise += money(row.amount_paise); }
    groups.set(key, item);
  }
  const items = [...groups.values()].map(row => ({
    ...row,
    net_sales_qty: row.sale_qty - row.sales_return_qty,
    net_sales_paise: row.sales_paise - row.sales_returns_paise,
    net_purchase_qty: row.purchase_qty - row.purchase_return_qty,
    net_purchase_paise: row.purchases_paise - row.purchase_returns_paise,
  }));
  return { ...reportMeta(period), items, count: items.length };
}

/** Read-only record of stock moved between a company's locations. */
export async function reportStockTransfers(db, options = {}) {
  const period = await reportPeriod(db, options);
  const company = options.companyId == null ? '' : ' AND st.company_id = ?';
  const binds = options.companyId == null
    ? [period.from_utc, period.to_exclusive_utc]
    : [period.from_utc, period.to_exclusive_utc, options.companyId];
  const { results } = await db.prepare(
    `SELECT st.id, st.product_id, p.name AS product_name,
            st.from_location_id, src.name AS from_location,
            st.to_location_id, dst.name AS to_location,
            st.qty, st.cost_paise, st.txn_date, st.narration, st.client_ref
       FROM stock_transfers st
       LEFT JOIN products p ON p.id = st.product_id AND p.company_id = st.company_id
       LEFT JOIN locations src ON src.id = st.from_location_id AND src.company_id = st.company_id
       LEFT JOIN locations dst ON dst.id = st.to_location_id AND dst.company_id = st.company_id
      WHERE st.txn_date >= ? AND st.txn_date < ?${company}
      ORDER BY st.txn_date, st.id`
  ).bind(...binds).all();
  const transfers = results.map(row => ({
    ...row, qty: money(row.qty), cost_paise: money(row.cost_paise),
  }));
  return {
    ...reportMeta(period), transfers, count: transfers.length,
    totals: {
      qty: transfers.reduce((total, row) => total + row.qty, 0),
      cost_paise: sum(transfers, 'cost_paise'),
    },
  };
}

// Reconstruct immutable stock movements, not today's remaining balances.
// Return lots may carry copied receipt dates: count them only at the note date.
async function stockEvents(db, endUtc, companyId = null) {
  const lotCompanyWhere = companyId == null ? '' : ' AND l.company_id = ?';
  const saleCompanyWhere = companyId == null ? '' : ' AND p_sale.company_id = ?';
  const creditCompanyWhere = companyId == null ? '' : ' AND cn.company_id = ?';
  const binds = companyId == null
    ? [endUtc, endUtc, endUtc]
    : [endUtc, companyId, endUtc, companyId, endUtc, companyId];
  const { results } = await db.prepare(
    `SELECT l.product_id, l.received_at AS occurred_at, 'receipt' AS event_type,
            l.id AS event_id, l.qty_in AS qty_delta, l.cost_in_paise AS value_delta,
            0 AS written_off_qty, 0 AS written_off_value_paise
       FROM stock_lots l
       WHERE l.received_at < ?${lotCompanyWhere}
        AND NOT EXISTS (
          SELECT 1 FROM return_allocations ra WHERE ra.lot_id = l.id AND ra.mode = 'new_lot'
        )
      UNION ALL
     SELECT sl.product_id, s.sold_at, 'sale', ca.id, -ca.qty, -ca.cost_paise, 0, 0
        FROM cogs_allocations ca
        JOIN sale_lines sl ON sl.id = ca.sale_line_id
        JOIN sales s ON s.client_ref = sl.sale_ref
        JOIN products p_sale ON p_sale.id = sl.product_id
       WHERE s.sold_at < ?${saleCompanyWhere}
      UNION ALL
     SELECT cnl.product_id, cn.note_date,
            CASE WHEN ra.mode = 'none' THEN 'return_written_off' ELSE 'return_to_stock' END,
            ra.id,
            CASE WHEN ra.mode = 'none' THEN 0 ELSE ra.qty END,
            CASE WHEN ra.mode = 'none' THEN 0 ELSE ra.cost_paise END,
            CASE WHEN ra.mode = 'none' THEN ra.qty ELSE 0 END,
            CASE WHEN ra.mode = 'none' THEN ra.cost_paise ELSE 0 END
        FROM return_allocations ra
        JOIN credit_note_lines cnl ON cnl.id = ra.credit_note_line_id
        JOIN credit_notes cn ON cn.client_ref = cnl.note_ref
       WHERE cn.note_date < ?${creditCompanyWhere}
       ORDER BY occurred_at, event_type, event_id`
  ).bind(...binds).all();
  return results;
}

export async function reportStockRegister(db, options = {}) {
  const bounds = asOfBounds(options);
  const period = await reportPeriod(db, { from: options.from, to: bounds.as_of });
  const events = await stockEvents(db, bounds.to_exclusive_utc, options.companyId);
  const productCompanyWhere = options.companyId == null ? '' : ' AND company_id = ?';
  const { results: products } = await db.prepare(
     `SELECT id, name, code, unit, tax_code, category, price, purchase_price_paise,
             minimum_stock_qty, is_active FROM products
       WHERE kind = 'good'${productCompanyWhere} ORDER BY name`
   ).bind(...(options.companyId == null ? [] : [options.companyId])).all();
  const byProduct = new Map(products.map(product => [product.id, {
    ...product, opening_qty: 0, opening_value_paise: 0, received_qty: 0,
    received_value_paise: 0, sold_qty: 0, sold_value_paise: 0,
    returned_qty: 0, returned_value_paise: 0, written_off_qty: 0,
    written_off_value_paise: 0, closing_qty: 0, closing_value_paise: 0, movements: [],
  }]));
  // Opening is everything before the period; received/sold are the period's own
  // movements; closing is opening plus those movements, i.e. every event up to
  // the as-of instant. Folding pre-period receipts into `received` would make a
  // one-day report claim the whole year's purchases.
  const startUtc = period.from_utc;
  for (const event of events) {
    const item = byProduct.get(event.product_id);
    if (!item) continue;
    const qty = money(event.qty_delta);
    const value = money(event.value_delta);
    item.closing_qty += qty;
    item.closing_value_paise += value;
    if (event.occurred_at < startUtc) {
      item.opening_qty += qty;
      item.opening_value_paise += value;
      continue;                      // not a movement of this period
    }
    if (event.event_type === 'receipt') {
      item.received_qty += qty; item.received_value_paise += value;
    } else if (event.event_type === 'sale') {
      item.sold_qty += -qty; item.sold_value_paise += -value;
    } else if (event.event_type === 'return_to_stock') {
      item.returned_qty += qty; item.returned_value_paise += value;
    } else if (event.event_type === 'return_written_off') {
      // Disposition is auditable, but damaged returns never enter stock.
      item.written_off_qty += money(event.written_off_qty);
      item.written_off_value_paise += money(event.written_off_value_paise);
    }
    item.movements.push({ ...event, qty_delta: qty, value_delta_paise: value });
  }
  const items = [...byProduct.values()];
  for (const item of items) {
    item.low_stock = item.is_active === 1 && item.minimum_stock_qty != null &&
      item.closing_qty <= item.minimum_stock_qty;
  }
  // A current snapshot also gets the direct lot rows as drill-down proof of the
  // closing total — alongside, never silently replacing it. If the two ever
  // disagree, that is exactly what reportStockIntegrity below exists to catch;
  // overwriting one with the other here would hide the disagreement instead.
  const isCurrent = !options.as_of || options.as_of === todayInIndia();
  const currentLots = isCurrent ? await stockReport(db, options.companyId) : undefined;
  const totals = {
    opening_qty: sum(items, 'opening_qty'), opening_value_paise: sum(items, 'opening_value_paise'),
    received_qty: sum(items, 'received_qty'), received_value_paise: sum(items, 'received_value_paise'),
    sold_qty: sum(items, 'sold_qty'), sold_value_paise: sum(items, 'sold_value_paise'),
    returned_qty: sum(items, 'returned_qty'), returned_value_paise: sum(items, 'returned_value_paise'),
    written_off_qty: sum(items, 'written_off_qty'), written_off_value_paise: sum(items, 'written_off_value_paise'),
    closing_qty: sum(items, 'closing_qty'), closing_value_paise: sum(items, 'closing_value_paise'),
  };
  const reconciliation = await reportStockIntegrity(db, {
    as_of: bounds.as_of, companyId: options.companyId,
  });
  return { ...reportMeta(period), as_of: bounds.as_of, items, current_lots: currentLots, totals, reconciliation };
}

/**
 * Lot-subledger value versus the Stock in Hand control account, at the same
 * instant. A nonzero difference is an integrity failure, not rounding — see
 * docs/phase3-reports.md. Never overwrite one figure from the other.
 */
export async function reportStockIntegrity(db, options = {}) {
  const bounds = asOfBounds(options);
  const isCurrent = !options.as_of || options.as_of === todayInIndia();

  // Current: stock_lots.cost_remaining_paise is the live carrying value, with
  // no date filter (that is what "remaining" already means). Historical: that
  // column only reflects today's state, so reconstruct the as-of value from
  // the same immutable event stream the stock register uses.
  const fifoValue = isCurrent
    ? money((await db.prepare(
        `SELECT COALESCE(SUM(cost_remaining_paise), 0) AS value_paise
           FROM stock_lots${options.companyId == null ? '' : ' WHERE company_id = ?'}`
      ).bind(...(options.companyId == null ? [] : [options.companyId])).first())?.value_paise)
    : (await stockEvents(db, bounds.to_exclusive_utc, options.companyId))
        .reduce((total, row) => total + money(row.value_delta), 0);

  const ledger = await db.prepare(
    `SELECT COALESCE(SUM(vl.debit_paise - vl.credit_paise), 0) AS value_paise
       FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
       WHERE vl.account_code = '1200' AND v.date < ?${options.companyId == null ? '' : ' AND v.company_id = ?'}`
  ).bind(...(options.companyId == null
    ? [bounds.to_exclusive_utc]
    : [bounds.to_exclusive_utc, options.companyId])).first();
  const ledgerValue = money(ledger?.value_paise);

  return {
    as_of: bounds.as_of,
    currency: 'INR', unit: 'paise',
    fifo_stock_paise: fifoValue,
    stock_in_hand_paise: ledgerValue,
    difference_paise: fifoValue - ledgerValue,
    reconciled: fifoValue === ledgerValue,
  };
}

export async function reportCashBook(db, options = {}) {
  const period = await reportPeriod(db, options);
  const company = options.companyId == null ? '' : ' AND v.company_id = ?';
  const openingBinds = options.companyId == null
    ? [period.from_utc] : [period.from_utc, options.companyId];
  const openingRow = await db.prepare(
    `SELECT COALESCE(SUM(vl.debit_paise - vl.credit_paise), 0) AS opening_paise
       FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
       WHERE vl.account_code = '1000' AND v.date < ?${company}`
  ).bind(...openingBinds).first();
  const { results } = await db.prepare(
    `SELECT v.id AS voucher_id, v.date, v.type, v.ref, v.narration,
            vl.id AS line_id, vl.debit_paise AS receipt_paise,
            vl.credit_paise AS payment_paise,
            vl.debit_paise - vl.credit_paise AS movement_paise
       FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
       WHERE vl.account_code = '1000' AND v.date >= ? AND v.date < ?${company}
      ORDER BY v.date, v.id, vl.id`
   ).bind(...(options.companyId == null
     ? [period.from_utc, period.to_exclusive_utc]
     : [period.from_utc, period.to_exclusive_utc, options.companyId])).all();
  let running = money(openingRow?.opening_paise);
  const entries = results.map(row => ({ ...row, receipt_paise: money(row.receipt_paise),
    payment_paise: money(row.payment_paise), movement_paise: money(row.movement_paise),
    running_balance_paise: running += money(row.movement_paise) }));
  return { ...reportMeta(period), account_code: '1000', opening_paise: money(openingRow?.opening_paise),
    entries, closing_paise: running,
    totals: { receipts_paise: sum(entries, 'receipt_paise'), payments_paise: sum(entries, 'payment_paise') } };
}

/**
 * Register across every one of this company's bank accounts: the account's
 * own metadata plus its net movement/closing position in the period, read
 * straight from bank_transactions — not from voucher_lines, since a transfer
 * posts no voucher (fifo-style cost carry, see 0041's design note) and would
 * be invisible to a voucher-based report.
 */
export async function reportBankRegister(db, options = {}) {
  const period = await reportPeriod(db, options);
  const company = options.companyId == null ? '' : ' AND company_id = ?';
  const binds = options.companyId == null ? [] : [options.companyId];
  const { results: accounts } = await db.prepare(
    `SELECT id, account_name, bank_name, is_active FROM bank_accounts
      WHERE 1=1${company} ORDER BY account_name`
  ).bind(...binds).all();

  const rows = [];
  for (const account of accounts) {
    const movementBinds = options.companyId == null
      ? [account.id, period.from_utc, period.to_exclusive_utc]
      : [account.id, period.from_utc, period.to_exclusive_utc, options.companyId];
    const movement = await db.prepare(
      `SELECT
          COALESCE(SUM(CASE WHEN kind = 'deposit' THEN amount_paise ELSE -amount_paise END), 0) AS net_paise,
          COUNT(*) AS txn_count
         FROM bank_transactions
        WHERE bank_account_id = ? AND txn_date >= ? AND txn_date < ?${company}`
    ).bind(...movementBinds).first();
    const adjustmentBinds = options.companyId == null
      ? [account.id, period.from_utc, period.to_exclusive_utc]
      : [account.id, period.from_utc, period.to_exclusive_utc, options.companyId];
    const adjustments = await db.prepare(
      `SELECT
          COALESCE(SUM(CASE WHEN kind IN ('interest_received', 'unidentified_receipt') THEN amount_paise ELSE -amount_paise END), 0) AS net_paise,
          COUNT(*) AS txn_count
         FROM bank_reconciliation_adjustments
        WHERE bank_account_id = ? AND txn_date >= ? AND txn_date < ?${company}`
    ).bind(...adjustmentBinds).first();
    const openingBinds = options.companyId == null
      ? [account.id, period.from_utc, period.to_exclusive_utc]
      : [account.id, period.from_utc, period.to_exclusive_utc, options.companyId];
    const opening = await db.prepare(
      `SELECT COALESCE(SUM(amount_paise), 0) AS net_paise, COUNT(*) AS txn_count
         FROM bank_opening_balances
        WHERE bank_account_id = ? AND txn_date >= ? AND txn_date < ?${company}`
    ).bind(...openingBinds).first();
    const saleMovementBinds = options.companyId == null
      ? [account.id, period.from_utc, period.to_exclusive_utc]
      : [account.id, period.from_utc, period.to_exclusive_utc, options.companyId];
    const saleMovement = await db.prepare(
      `SELECT COALESCE(SUM(sp.amount_paise), 0) AS net_paise, COUNT(*) AS txn_count
         FROM sale_payments sp
         JOIN sales s ON s.client_ref = sp.sale_ref AND s.company_id = sp.company_id
        WHERE sp.bank_account_id = ?
          AND COALESCE(s.business_date, s.sold_at) >= ?
          AND COALESCE(s.business_date, s.sold_at) < ?${company.replaceAll('company_id', 's.company_id')}`
    ).bind(...saleMovementBinds).first();
    const chequeCompany = options.companyId == null ? '' : ' AND company_id = ?';
    const chequeBinds = options.companyId == null
      ? ['received', account.id, period.from, period.to_exclusive, 'cleared']
      : ['received', account.id, period.from, period.to_exclusive, 'cleared', options.companyId];
    const chequeMovement = await db.prepare(
      'SELECT COALESCE(SUM(CASE WHEN direction = ? THEN amount_paise ELSE -amount_paise END), 0) AS net_paise, COUNT(*) AS txn_count FROM cheque_instruments WHERE bank_account_id = ? AND cleared_on >= ? AND cleared_on < ? AND status = ?' + chequeCompany
    ).bind(...chequeBinds).first();
    rows.push({
      bank_account_id: account.id, account_name: account.account_name,
      bank_name: account.bank_name, is_active: account.is_active === 1,
      net_movement_paise: money((movement?.net_paise ?? 0) + (adjustments?.net_paise ?? 0) +
        (opening?.net_paise ?? 0) + (saleMovement?.net_paise ?? 0) + (chequeMovement?.net_paise ?? 0)),
      transaction_count: (movement?.txn_count ?? 0) + (adjustments?.txn_count ?? 0) +
        (opening?.txn_count ?? 0) + (saleMovement?.txn_count ?? 0) + (chequeMovement?.txn_count ?? 0),
    });
  }
  return { ...reportMeta(period), accounts: rows,
    total_net_movement_paise: sum(rows, 'net_movement_paise') };
}

/**
 * Every active loan with its EMI and current outstanding principal. Not
 * period-scoped like the other reports — "what is currently owed" is a
 * point-in-time fact, and an as-of filter would need the same amortization
 * replay recordLoanPayment already does, which belongs in loans.js, not
 * duplicated here. emi_paise mirrors the GET /loan-accounts projection.
 */
export async function reportLoanSummary(db, options = {}) {
  const company = options.companyId == null ? '' : ' AND company_id = ?';
  const binds = options.companyId == null ? [] : [options.companyId];
  const { results } = await db.prepare(
    `SELECT id, lender_name, principal_paise, annual_rate_bps, tenure_months,
            outstanding_principal_paise, is_active
       FROM loan_accounts WHERE 1=1${company} ORDER BY lender_name`
  ).bind(...binds).all();
  const loans = results.map(row => ({
    loan_account_id: row.id, lender_name: row.lender_name,
    principal_paise: money(row.principal_paise), annual_rate_bps: row.annual_rate_bps,
    tenure_months: row.tenure_months, outstanding_principal_paise: money(row.outstanding_principal_paise),
    is_active: row.is_active === 1,
  }));
  return { currency: 'INR', unit: 'paise', loans,
    total_outstanding_paise: sum(loans.filter(l => l.is_active), 'outstanding_principal_paise') };
}

/** Expense total per category for the period, plus other income — the
 * closest thing to a P&L breakdown for these two new subsystems. */
export async function reportExpenseSummary(db, options = {}) {
  const period = await reportPeriod(db, options);
  const company = options.companyId == null ? '' : ' AND et.company_id = ?';
  const binds = options.companyId == null
    ? [period.from_utc, period.to_exclusive_utc]
    : [period.from_utc, period.to_exclusive_utc, options.companyId];
  const { results: categories } = await db.prepare(
    `SELECT ec.id, ec.name, COALESCE(SUM(et.amount_paise), 0) AS total_paise, COUNT(et.id) AS txn_count
       FROM expense_categories ec
       LEFT JOIN expense_transactions et
         ON et.expense_category_id = ec.id AND et.txn_date >= ? AND et.txn_date < ?${company}
      GROUP BY ec.id, ec.name
      ORDER BY ec.name`
  ).bind(...binds).all();
  const incomeCompany = options.companyId == null ? '' : ' AND company_id = ?';
  const incomeBinds = options.companyId == null
    ? [period.from_utc, period.to_exclusive_utc]
    : [period.from_utc, period.to_exclusive_utc, options.companyId];
  const otherIncome = await db.prepare(
    `SELECT COALESCE(SUM(amount_paise), 0) AS total_paise FROM other_income_transactions
      WHERE txn_date >= ? AND txn_date < ?${incomeCompany}`
  ).bind(...incomeBinds).first();
  const rows = categories.map(row => ({
    expense_category_id: row.id, name: row.name,
    total_paise: money(row.total_paise), transaction_count: row.txn_count,
  }));
  return { ...reportMeta(period), categories: rows,
    total_expense_paise: sum(rows, 'total_paise'),
    other_income_paise: money(otherIncome?.total_paise) };
}

/** Paginated, company-scoped detail rows for the expense transaction report. */
export async function reportExpenseTransactionRegister(db, options = {}) {
  const period = await reportPeriod(db, options);
  const limit = options.limit ?? 100;
  const offset = options.offset ?? 0;
  const company = options.companyId == null ? '' : ' AND et.company_id = ?';
  const binds = options.companyId == null
    ? [period.from_utc, period.to_exclusive_utc, limit + 1, offset]
    : [period.from_utc, period.to_exclusive_utc, options.companyId, limit + 1, offset];
  const { results } = await db.prepare(
    `SELECT et.id, et.expense_category_id, ec.name AS category_name,
            et.amount_paise, et.mode, et.txn_date, et.narration, et.client_ref
       FROM expense_transactions et
       JOIN expense_categories ec
         ON ec.id = et.expense_category_id AND ec.company_id = et.company_id
      WHERE et.txn_date >= ? AND et.txn_date < ?${company}
      ORDER BY et.txn_date DESC, et.id DESC
      LIMIT ? OFFSET ?`
  ).bind(...binds).all();
  return {
    ...reportMeta(period),
    transactions: results.slice(0, limit).map(row => ({
      ...row,
      amount_paise: money(row.amount_paise),
    })),
    limit,
    offset,
    has_more: results.length > limit,
  };
}

/** Item attribution for expenses is optional and descriptive; no ledger value is recomputed. */
export async function reportExpenseItemRegister(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) throw new Error('company scope is required for expense item report');
  const period = await reportPeriod(db, options);
  const limit = options.limit ?? 100;
  const offset = options.offset ?? 0;
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    throw new Error('limit must be an integer from 1 to 500');
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    throw new Error('offset must be a non-negative safe integer');
  }
  const binds = [companyId, period.from_utc, period.to_exclusive_utc];
  const totalsRow = await db.prepare(
    `SELECT COALESCE(SUM(amount_paise), 0) AS total_paise
       FROM expense_transactions
      WHERE company_id = ? AND txn_date >= ? AND txn_date < ?`
  ).bind(...binds).first();
  const totalPaise = Number(totalsRow?.total_paise ?? 0);
  if (!Number.isSafeInteger(totalPaise) || totalPaise < 0) {
    throw new Error('expense item report total exceeds the safe integer paise range');
  }
  const { results } = await db.prepare(
    `SELECT item_id,
            CASE WHEN item_id IS NULL THEN 'Unassigned' ELSE MAX(item_name) END AS item_name,
            SUM(amount_paise) AS total_paise, COUNT(*) AS transaction_count
       FROM expense_transactions
      WHERE company_id = ? AND txn_date >= ? AND txn_date < ?
      GROUP BY item_id
      ORDER BY CASE WHEN item_id IS NULL THEN 1 ELSE 0 END, MAX(item_name) COLLATE NOCASE, item_id
      LIMIT ? OFFSET ?`
  ).bind(...binds, limit + 1, offset).all();
  const items = results.slice(0, limit).map(row => {
    const itemTotal = Number(row.total_paise);
    const transactionCount = Number(row.transaction_count);
    if (!Number.isSafeInteger(itemTotal) || itemTotal < 0 ||
        !Number.isSafeInteger(transactionCount) || transactionCount < 0) {
      throw new Error('expense item report row exceeds the safe integer range');
    }
    return { item_id: row.item_id ?? null, item_name: row.item_name, total_paise: itemTotal, transaction_count: transactionCount };
  });
  return {
    ...reportMeta(period),
    items,
    total_expense_paise: totalPaise,
    limit,
    offset,
    has_more: results.length > limit,
  };
}

/** Paginated, company-scoped detail rows for the Other Income report. */
export async function reportOtherIncomeTransactionRegister(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) {
    throw new Error('company scope is required for other income transactions');
  }
  const period = await reportPeriod(db, options);
  const limit = options.limit ?? 100;
  const offset = options.offset ?? 0;
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    throw new Error('limit must be an integer from 1 to 500');
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    throw new Error('offset must be a non-negative safe integer');
  }
  const { results } = await db.prepare(
    `SELECT id, amount_paise, mode, txn_date, narration, client_ref
       FROM other_income_transactions
      WHERE company_id = ? AND txn_date >= ? AND txn_date < ?
      ORDER BY txn_date DESC, id DESC
      LIMIT ? OFFSET ?`
  ).bind(companyId, period.from_utc, period.to_exclusive_utc, limit + 1, offset).all();
  return {
    ...reportMeta(period),
    transactions: results.slice(0, limit).map(row => ({
      ...row,
      amount_paise: money(row.amount_paise),
    })),
    limit,
    offset,
    has_more: results.length > limit,
  };
}

/** Optional item attribution for saved Other Income; never recalculates postings. */
export async function reportOtherIncomeItemRegister(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) throw new Error('company scope is required for other income item report');
  const period = await reportPeriod(db, options);
  const limit = options.limit ?? 100;
  const offset = options.offset ?? 0;
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) throw new Error('limit must be an integer from 1 to 500');
  if (!Number.isSafeInteger(offset) || offset < 0) throw new Error('offset must be a non-negative safe integer');
  const binds = [companyId, period.from_utc, period.to_exclusive_utc];
  const totalsRow = await db.prepare(
    `SELECT COALESCE(SUM(amount_paise), 0) AS total_paise
       FROM other_income_transactions
      WHERE company_id = ? AND txn_date >= ? AND txn_date < ?`
  ).bind(...binds).first();
  const totalPaise = Number(totalsRow?.total_paise ?? 0);
  if (!Number.isSafeInteger(totalPaise) || totalPaise < 0) throw new Error('other income item report total exceeds the safe integer paise range');
  const { results } = await db.prepare(
    `SELECT item_id,
            CASE WHEN item_id IS NULL THEN 'Unassigned' ELSE MAX(item_name) END AS item_name,
            SUM(amount_paise) AS total_paise, COUNT(*) AS transaction_count
       FROM other_income_transactions
      WHERE company_id = ? AND txn_date >= ? AND txn_date < ?
      GROUP BY item_id
      ORDER BY CASE WHEN item_id IS NULL THEN 1 ELSE 0 END, MAX(item_name) COLLATE NOCASE, item_id
      LIMIT ? OFFSET ?`
  ).bind(...binds, limit + 1, offset).all();
  const items = results.slice(0, limit).map(row => {
    const amount = Number(row.total_paise);
    const count = Number(row.transaction_count);
    if (!Number.isSafeInteger(amount) || amount < 0 || !Number.isSafeInteger(count) || count < 0) {
      throw new Error('other income item report row exceeds the safe integer range');
    }
    return { item_id: row.item_id ?? null, item_name: row.item_name, total_paise: amount, transaction_count: count };
  });
  return { ...reportMeta(period), items, total_income_paise: totalPaise, limit, offset, has_more: results.length > limit };
}

/** Category attribution is descriptive metadata; totals always use saved income rows. */
export async function reportOtherIncomeCategoryRegister(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) throw new Error('company scope is required for other income category report');
  const period = await reportPeriod(db, options);
  const limit = options.limit ?? 100;
  const offset = options.offset ?? 0;
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) throw new Error('limit must be an integer from 1 to 500');
  if (!Number.isSafeInteger(offset) || offset < 0) throw new Error('offset must be a non-negative safe integer');
  const binds = [companyId, period.from_utc, period.to_exclusive_utc];
  const totalsRow = await db.prepare(
    `SELECT COALESCE(SUM(amount_paise), 0) AS total_paise
       FROM other_income_transactions
      WHERE company_id = ? AND txn_date >= ? AND txn_date < ?`
  ).bind(...binds).first();
  const totalPaise = Number(totalsRow?.total_paise ?? 0);
  if (!Number.isSafeInteger(totalPaise) || totalPaise < 0) throw new Error('other income category report total exceeds the safe integer paise range');
  const { results } = await db.prepare(
    `SELECT category_name, SUM(amount_paise) AS total_paise, COUNT(*) AS transaction_count
       FROM other_income_transactions
      WHERE company_id = ? AND txn_date >= ? AND txn_date < ?
      GROUP BY category_name COLLATE NOCASE
      ORDER BY CASE WHEN category_name IS NULL THEN 1 ELSE 0 END, category_name COLLATE NOCASE
      LIMIT ? OFFSET ?`
  ).bind(...binds, limit + 1, offset).all();
  const categories = results.slice(0, limit).map(row => {
    const amount = Number(row.total_paise);
    const count = Number(row.transaction_count);
    if (!Number.isSafeInteger(amount) || amount < 0 || !Number.isSafeInteger(count) || count < 0) {
      throw new Error('other income category report row exceeds the safe integer range');
    }
    return { category_name: row.category_name ?? 'Unassigned', total_paise: amount, transaction_count: count };
  });
  return { ...reportMeta(period), categories, total_income_paise: totalPaise, limit, offset, has_more: results.length > limit };
}

/** Paginated, company-scoped report of saved TDS deductions on service receipts. */
export async function reportTdsReceivableRegister(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) {
    throw new Error('company scope is required for TDS receivable');
  }
  const period = await reportPeriod(db, options);
  const limit = options.limit ?? 100;
  const offset = options.offset ?? 0;
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    throw new Error('limit must be an integer from 1 to 500');
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    throw new Error('offset must be a non-negative safe integer');
  }
  const { results } = await db.prepare(
    `SELECT a.id, a.receipt_ref, a.invoice_ref, a.deductor_ref,
            a.tds_section_code, a.payment_code, a.tds_rate_bps,
            a.tds_event_date, a.tds_base_paise, a.tds_deducted_paise,
            a.gross_allocated_paise, a.matched_paise, a.reconciliation_status
       FROM tds_receipt_allocations a
       JOIN service_receipts r
         ON r.company_id = a.company_id AND r.client_ref = a.receipt_ref
      WHERE a.company_id = ? AND a.tds_event_date >= ? AND a.tds_event_date < ?
        AND a.tds_deducted_paise > 0
      ORDER BY a.tds_event_date DESC, a.id DESC
      LIMIT ? OFFSET ?`
  ).bind(companyId, period.from, period.to_exclusive, limit + 1, offset).all();
  return {
    ...reportMeta(period),
    allocations: results.slice(0, limit).map(row => ({
      ...row,
      tds_base_paise: money(row.tds_base_paise),
      tds_deducted_paise: money(row.tds_deducted_paise),
      gross_allocated_paise: money(row.gross_allocated_paise),
      matched_paise: money(row.matched_paise),
    })),
    limit,
    offset,
    has_more: results.length > limit,
  };
}

/** TDS withheld on supplier payments, using the saved deduction and payment rows. */
export async function reportTdsPayableRegister(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) {
    throw new Error('company scope is required for TDS payable');
  }
  const period = await reportPeriod(db, options);
  const limit = options.limit ?? 100;
  const offset = options.offset ?? 0;
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    throw new Error('limit must be an integer from 1 to 500');
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    throw new Error('offset must be a non-negative safe integer');
  }
  const { results } = await db.prepare(
    `SELECT d.id, d.section_code, d.gross_paise, d.tds_paise, d.net_paise,
            t.client_ref, t.party_id, p.name AS party_name,
            date(t.txn_date, '+5 hours', '+30 minutes') AS payment_date
       FROM vendor_tds_deductions d
       JOIN party_transactions t
         ON t.id = d.party_transaction_id AND t.company_id = d.company_id
       JOIN parties p
         ON p.id = t.party_id AND p.company_id = t.company_id
      WHERE d.company_id = ? AND t.kind = 'payment' AND d.tds_paise > 0
        AND t.txn_date >= ? AND t.txn_date < ?
      ORDER BY t.txn_date DESC, d.id DESC
      LIMIT ? OFFSET ?`
  ).bind(companyId, period.from_utc, period.to_exclusive_utc, limit + 1, offset).all();
  return {
    ...reportMeta(period),
    deductions: results.slice(0, limit).map(row => ({
      ...row,
      gross_paise: money(row.gross_paise),
      tds_paise: money(row.tds_paise),
      net_paise: money(row.net_paise),
    })),
    limit,
    offset,
    has_more: results.length > limit,
  };
}

/** TCS collected on sales, using the saved collection and invoice-date rows. */
export async function reportTcsReceivableRegister(db, options = {}) {
  const companyId = options.companyId;
  if (typeof companyId !== 'string' || !companyId) {
    throw new Error('company scope is required for TCS receivable');
  }
  const period = await reportPeriod(db, options);
  const limit = options.limit ?? 100;
  const offset = options.offset ?? 0;
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    throw new Error('limit must be an integer from 1 to 500');
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    throw new Error('offset must be a non-negative safe integer');
  }
  const { results } = await db.prepare(
    `SELECT c.id, c.sale_ref, c.section_code, c.financial_year,
            c.gross_paise, c.tcs_paise, c.party_id, p.name AS party_name,
            i.invoice_date
       FROM party_tcs_collections c
       JOIN party_invoices i
         ON i.company_id = c.company_id AND i.party_id = c.party_id AND i.sale_ref = c.sale_ref
       JOIN parties p
         ON p.company_id = c.company_id AND p.id = c.party_id
      WHERE c.company_id = ? AND i.invoice_date >= ? AND i.invoice_date < ?
        AND c.tcs_paise > 0
      ORDER BY i.invoice_date DESC, c.id DESC
      LIMIT ? OFFSET ?`
  ).bind(companyId, period.from, period.to_exclusive, limit + 1, offset).all();
  return {
    ...reportMeta(period),
    collections: results.slice(0, limit).map(row => ({
      ...row,
      gross_paise: money(row.gross_paise),
      tcs_paise: money(row.tcs_paise),
    })),
    limit,
    offset,
    has_more: results.length > limit,
  };
}

/** Fixed-asset register: cost, accumulated depreciation, and net book value
 * (the figure that actually belongs on a balance sheet) per asset. */
export async function reportFixedAssetRegister(db, options = {}) {
  const company = options.companyId == null ? '' : ' AND company_id = ?';
  const binds = options.companyId == null ? [] : [options.companyId];
  const { results } = await db.prepare(
    `SELECT id, asset_name, category, cost_paise, depreciable_paise,
            accumulated_depreciation_paise, purchased_on, is_active
       FROM fixed_assets WHERE 1=1${company} ORDER BY asset_name`
  ).bind(...binds).all();
  const assets = results.map(row => ({
    fixed_asset_id: row.id, asset_name: row.asset_name, category: row.category,
    cost_paise: money(row.cost_paise), accumulated_depreciation_paise: money(row.accumulated_depreciation_paise),
    net_book_value_paise: money(row.cost_paise) - money(row.accumulated_depreciation_paise),
    purchased_on: row.purchased_on, is_active: row.is_active === 1,
  }));
  return { currency: 'INR', unit: 'paise', assets,
    total_cost_paise: sum(assets, 'cost_paise'),
    total_net_book_value_paise: sum(assets, 'net_book_value_paise') };
}

export async function reportDayBook(db, options = {}) {
  const period = await reportPeriod(db, options);
  const { results } = await db.prepare(
    `SELECT v.id AS voucher_id, v.date, v.type, v.ref, v.narration,
            vl.id AS line_id, vl.account_code, a.name AS account_name,
            vl.debit_paise, vl.credit_paise
       FROM vouchers v JOIN voucher_lines vl ON vl.voucher_id = v.id
       JOIN accounts a ON a.code = vl.account_code
       WHERE v.date >= ? AND v.date < ?${options.companyId == null ? '' : ' AND v.company_id = ?'}
      ORDER BY v.date, v.id, vl.id`
   ).bind(...(options.companyId == null
     ? [period.from_utc, period.to_exclusive_utc]
     : [period.from_utc, period.to_exclusive_utc, options.companyId])).all();
  const groups = new Map();
  for (const row of results) {
    if (!groups.has(row.voucher_id)) groups.set(row.voucher_id, {
      voucher_id: row.voucher_id, date: row.date, type: row.type, ref: row.ref,
      narration: row.narration, debit_paise: 0, credit_paise: 0, lines: [],
    });
    const voucher = groups.get(row.voucher_id);
    const line = { ...row, debit_paise: money(row.debit_paise), credit_paise: money(row.credit_paise) };
    voucher.lines.push(line); voucher.debit_paise += line.debit_paise; voucher.credit_paise += line.credit_paise;
  }
  const vouchers = [...groups.values()];
  if (vouchers.some(voucher => voucher.debit_paise !== voucher.credit_paise)) {
    throw new Error('unbalanced voucher in day book');
  }
  return { ...reportMeta(period), vouchers, count: vouchers.length,
    totals: { debit_paise: sum(vouchers, 'debit_paise'), credit_paise: sum(vouchers, 'credit_paise') } };
}
