import { divRound } from "./gst.js";
import { parseQuantityMilli, quantityFromMilli } from './quantity.js';

function assert(cond) { if (!cond) throw new Error("Assertion failed"); }

export class InsufficientStock extends Error {
  constructor(productId, wanted, available) {
    super(`insufficient stock for ${productId}: wanted ${wanted}, have ${available}`);
    this.productId = productId;
    this.wanted = wanted;
    this.available = available;
  }
}

export class PurchaseReturnRejection extends Error {
  constructor(message) {
    super(message);
  }
}

function returnCost(costRemaining, qtyTaken, qtyRemaining) {
  if (qtyTaken === qtyRemaining) return costRemaining;
  const product = costRemaining * qtyTaken;
  const half = Math.floor(qtyRemaining / 2);
  if (!Number.isSafeInteger(product) || product > Number.MAX_SAFE_INTEGER - half) {
    throw new PurchaseReturnRejection('supplier return allocation arithmetic exceeds safe integer range');
  }
  return divRound(product, qtyRemaining);
}

/**
 * Plan the consumption of `qty` units of `item`, oldest lot first.
 *
 * Read-only: returns the allocations and the UPDATE statements that would
 * apply them, without running anything. The caller puts those statements into
 * the same D1 batch() as the sale itself, so stock cannot move unless the
 * sale is also recorded.
 *
 * @param db    D1 database binding
 * @param item  {{id, kind}} — `kind: "service"` consumes nothing
 * @param qty   positive integer
 * @returns {Promise<{allocations: Array, cogsPaise: number, statements: Array}>}
 * @throws {InsufficientStock} when the lots cannot cover `qty`
 */
/**
 * @param locationId  F2: when given, FIFO only considers lots at that
 *   location — stock at a different godown cannot cover this sale. `null`
 *   (the default) means every location, preserving the exact behavior
 *   call sites had before locations existed, which single-location callers
 *   that haven't been updated yet still rely on.
 */
export async function planConsume(db, item, qty, companyId = null, locationId = null) {
  if (item.kind === 'service') {
    // A service has nothing to deplete and no cost of goods. One early return
    // here is why no caller downstream needs to know the difference, and why
    // a service line can never trip an oversell check.
    return { allocations: [], cogsPaise: 0, statements: [] };
  }

  const requestedMilli = parseQuantityMilli(qty, { allowZero: false, maxMilli: 100_000_000 });

  const companyWhere = companyId === null ? '' : ' AND company_id = ?';
  const locationWhere = locationId === null ? '' : ' AND location_id = ?';
  const binds = [item.id];
  if (companyId !== null) binds.push(companyId);
  if (locationId !== null) binds.push(locationId);
  const { results: lots } = await db
    .prepare(
      `SELECT id, qty_remaining_milli, cost_remaining_paise, received_at
         FROM stock_lots
        WHERE product_id = ?${companyWhere}${locationWhere} AND qty_remaining_milli > 0
        ORDER BY received_at, id`   // this ordering is the FIFO queue
    )
    .bind(...binds)
    .all();

  const plan = planConsumeLots(item, lots, requestedMilli);
  const statements = plan.allocations.map(allocation => {
    const companyUpdate = companyId === null ? '' : ' AND company_id = ?';
    const updateBinds = companyId === null
      ? [allocation.qty_milli, allocation.costPaise, allocation.lotId]
      : [allocation.qty_milli, allocation.costPaise, allocation.lotId, companyId];
    return db.prepare(
      `UPDATE stock_lots
          SET qty_remaining_milli = qty_remaining_milli - ?,
              cost_remaining_paise = cost_remaining_paise - ?
        WHERE id = ?${companyUpdate}`
    ).bind(...updateBinds);
  });
  return { ...plan, statements };
}

/** Apply the canonical FIFO allocation arithmetic to a lot snapshot without mutating it. */
export function planConsumeLots(item, lots, requestedMilli) {
  if (!Array.isArray(lots) || !Number.isSafeInteger(requestedMilli) || requestedMilli < 1 || requestedMilli > 100_000_000) {
    throw new TypeError('FIFO lot snapshot or requested quantity is invalid');
  }
  if (item.kind === 'service') {
    return { allocations: [], cogsPaise: 0, statements: [], remainingLots: lots.map(lot => ({ ...lot })) };
  }
  const orderedLots = lots
    .filter(lot => lot.qty_remaining_milli > 0)
    .slice()
    .sort((a, b) => a.received_at < b.received_at ? -1 : a.received_at > b.received_at ? 1 : a.id - b.id);
  const available = orderedLots.reduce((total, lot) => total + lot.qty_remaining_milli, 0);
  if (available < requestedMilli) {
    throw new InsufficientStock(item.id, quantityFromMilli(requestedMilli), quantityFromMilli(available));
  }

  const allocations = [];
  const remainingLots = lots.map(lot => ({ ...lot }));
  const remainingById = new Map(remainingLots.map(lot => [lot.id, lot]));
  let need = requestedMilli;
  let cogsPaise = 0;

  for (const lot of orderedLots) {
    if (need === 0) break;

    const take = Math.min(need, lot.qty_remaining_milli);

    // Taking the whole lot takes the whole remaining cost. Computing it as a
    // proportion instead could round to a paisa less and strand it in a lot
    // with zero quantity, where it would sit in the stock valuation forever.
    const cost = take === lot.qty_remaining_milli
      ? lot.cost_remaining_paise
      : divRound(lot.cost_remaining_paise * take, lot.qty_remaining_milli);

    allocations.push({ lotId: lot.id, qty: quantityFromMilli(take), qty_milli: take, costPaise: cost });
    const remaining = remainingById.get(lot.id);
    remaining.qty_remaining_milli -= take;
    remaining.cost_remaining_paise -= cost;

    cogsPaise += cost;
    need -= take;
  }

  return { allocations, cogsPaise, statements: [], remainingLots };
}

/**
 * Plan removal of stock received on one purchase line, oldest source lot first.
 *
 * A purchase currently creates one lot per line, but keeping the planner
 * allocation-based means future GRN/lot splitting does not change the debit-note
 * contract. The assertion statement is deliberately tied to the debit-note line
 * that the caller inserts before this plan runs. A stale or missing lot creates
 * a zero-quantity allocation, which violates the table CHECK and rolls back the
 * complete D1 batch rather than allowing a zero-row UPDATE to succeed silently.
 */
export async function planPurchaseReturn(db, purchaseLineId, qty, debitNoteRef, companyId = null) {
  if (!Number.isSafeInteger(purchaseLineId) || purchaseLineId <= 0 ||
      !Number.isSafeInteger(qty) || qty <= 0 ||
      typeof debitNoteRef !== 'string' || debitNoteRef.length === 0) {
    throw new PurchaseReturnRejection(
      'purchaseLineId, qty and debitNoteRef must be valid positive values'
    );
  }

  const companyWhere = companyId === null ? '' : ' AND company_id = ?';
  const companyBinds = companyId === null ? [purchaseLineId] : [purchaseLineId, companyId];
  const { results: lots } = await db.prepare(`
      SELECT id, product_id, purchase_line_id, qty_remaining, cost_remaining_paise
        FROM stock_lots
       WHERE purchase_line_id = ?${companyWhere} AND qty_remaining > 0
       ORDER BY received_at, id
    `).bind(...companyBinds).all();

  let available = 0;
  for (const lot of lots) {
    if (!Number.isSafeInteger(lot.id) || lot.id <= 0 ||
        !Number.isSafeInteger(lot.purchase_line_id) || lot.purchase_line_id !== purchaseLineId ||
        !Number.isSafeInteger(lot.qty_remaining) || lot.qty_remaining <= 0 ||
        !Number.isSafeInteger(lot.cost_remaining_paise) || lot.cost_remaining_paise < 0 ||
        available > Number.MAX_SAFE_INTEGER - lot.qty_remaining) {
      throw new PurchaseReturnRejection('invalid supplier return stock state');
    }
    available += lot.qty_remaining;
  }
  if (available < qty) {
    throw new PurchaseReturnRejection(
      `insufficient stock for purchase line ${purchaseLineId}: wanted ${qty}, have ${available}`
    );
  }

  const allocations = [];
  const statements = [];
  let remaining = qty;
  let costPaise = 0;

  for (const lot of lots) {
    if (remaining === 0) break;
    const take = Math.min(remaining, lot.qty_remaining);
    const cost = returnCost(lot.cost_remaining_paise, take, lot.qty_remaining);
    if (!Number.isSafeInteger(cost) || cost < 0 || cost > lot.cost_remaining_paise ||
        costPaise > Number.MAX_SAFE_INTEGER - cost) {
      throw new PurchaseReturnRejection('supplier return cost exceeds safe integer range');
    }

    allocations.push({
      lotId: lot.id,
      purchaseLineId,
      qty: take,
      costPaise: cost,
    });
    costPaise += cost;
    remaining -= take;

    const lotCompanyWhere = companyId === null ? '' : ' AND company_id = ?';
    const lotCompanyBinds = companyId === null ? [] : [companyId];
    statements.push(
      db.prepare(`
        INSERT INTO purchase_return_allocations
          (debit_note_line_id, purchase_line_id, lot_id, qty, cost_paise, mode)
        SELECT (SELECT id FROM purchase_debit_note_lines
                 WHERE note_ref = ? AND purchase_line_id = ?), ?, ?, 0, 0, 'original_lot'
         WHERE NOT EXISTS (
           SELECT 1 FROM stock_lots
             WHERE id = ? AND purchase_line_id = ?${lotCompanyWhere}
              AND qty_remaining = ? AND cost_remaining_paise = ?
         )
      `).bind(
        debitNoteRef, purchaseLineId, purchaseLineId, lot.id,
         lot.id, purchaseLineId, ...lotCompanyBinds,
         lot.qty_remaining, lot.cost_remaining_paise,
      ),
      db.prepare(`
        UPDATE stock_lots
           SET qty_remaining = qty_remaining - ?,
               cost_remaining_paise = cost_remaining_paise - ?
         WHERE id = ? AND purchase_line_id = ?${lotCompanyWhere}
       `).bind(take, cost, lot.id, purchaseLineId, ...lotCompanyBinds),
    );
  }

  if (remaining !== 0) {
    throw new PurchaseReturnRejection('insufficient stock for supplier return');
  }
  return { allocations, costPaise, statements };
}

/**
 * Current quantity and value of stock on hand, per item.
 *
 * Value is the sum of cost remaining, which is the FIFO carrying value by
 * construction — there is no separate valuation pass to disagree with it.
 * Services are excluded: they have no stock to report.
 */
export async function stockReport(db, companyId = null) {
  const companyWhere = companyId === null ? '' : ' AND p.company_id = ?';
  const lotJoinCompany = companyId === null ? '' : ' AND l.company_id = p.company_id';
  const binds = companyId === null ? [] : [companyId];
  const { results } = await db
    .prepare(
      `SELECT p.id, p.name, p.unit, p.tax_code,
              COALESCE(SUM(l.qty_remaining), 0)        AS qty,
              COALESCE(SUM(l.cost_remaining_paise), 0) AS value_paise
         FROM products p
         LEFT JOIN stock_lots l ON l.product_id = p.id${lotJoinCompany}
        WHERE p.kind = 'good'${companyWhere}
        GROUP BY p.id
        ORDER BY p.name`
    ).bind(...binds)
    .all();
  return results;
}

/**
 * A costed lot: qty and cost in, both fully remaining.
 *
 * `linkPurchaseLine` decides where purchase_line_id comes from:
 *
 *  - true  (a purchase): fill it with (SELECT MAX(id) FROM purchase_lines). The
 *    line was inserted immediately before this lot in the same ordered batch,
 *    and an uncommitted row of a concurrent transaction is not visible, so
 *    MAX(id) is exactly that line.
 *
 *  - false (opening stock): there is NO purchase line, so purchase_line_id must
 *    be NULL — the column is nullable precisely for this "opening stock rather
 *    than a recorded purchase" case. Defaulting to the MAX(id) sub-select here
 *    was a real bug: it attributed every opening-stock lot to whatever supplier
 *    line happened to be inserted last, from an unrelated product, producing a
 *    false audit trail. See test/api.test.js.
 */
/**
 * @param locationId  F2: which godown receives this lot. null is only valid
 *   for a company that predates locations (its lots already carry
 *   'loc_main_<company>' from the 0040 backfill; a NULL here would create a
 *   lot the location-scoped FIFO query in planConsume could never see).
 */
export function lotInsert(db, {
  productId, qty, costPaise, receivedAt = null, linkPurchaseLine = false, companyId = null, locationId = null,
}) {
  const qtyMilli = parseQuantityMilli(qty, { allowZero: false, maxMilli: 100_000_000 });
  const purchaseLine = linkPurchaseLine ? '(SELECT MAX(id) FROM purchase_lines)' : 'NULL';
  const companyColumn = companyId === null ? '' : ', company_id';
  const companyValue = companyId === null ? '' : ', ?';
  const locationColumn = locationId === null ? '' : ', location_id';
  const locationValue = locationId === null ? '' : ', ?';
  const binds = [productId, qty, qty, qtyMilli, qtyMilli, costPaise, costPaise, receivedAt];
  if (companyId !== null) binds.push(companyId);
  if (locationId !== null) binds.push(locationId);
  return db.prepare(
    `INSERT INTO stock_lots
       (product_id, qty_in, qty_remaining, qty_in_milli, qty_remaining_milli,
        cost_in_paise, cost_remaining_paise,
         purchase_line_id, received_at${companyColumn}${locationColumn})
     VALUES (?, ?, ?, ?, ?, ?, ?, ${purchaseLine}, COALESCE(?, CURRENT_TIMESTAMP)${companyValue}${locationValue})`
  ).bind(...binds);
}

/**
 * F2: move stock between two locations at unchanged cost. Not a sale and not
 * a purchase, so no COGS and no ledger voucher — the stock account's total
 * balance is unaffected; only which location holds it changes. Returns the
 * consumption statements (from planConsume at the source) plus one lotInsert
 * at the destination, for the caller to put in one batch with the
 * stock_transfers row — exactly like every other fifo.js planner, this never
 * executes anything itself.
 */
export async function planTransfer(db, item, qty, companyId, fromLocationId, toLocationId) {
  if (fromLocationId === toLocationId) {
    throw new Error('source and destination location must differ');
  }
  const plan = await planConsume(db, item, qty, companyId, fromLocationId);
  // The transferred cost is the FIFO cost just removed from the source — the
  // destination lot is NOT re-costed. Changing valuation mid-transfer would
  // let moving stock between two of a company's own locations create or
  // destroy inventory value, which a transfer must never do.
  const statements = [
    ...plan.statements,
    lotInsert(db, {
      productId: item.id, qty, costPaise: plan.cogsPaise, companyId, locationId: toLocationId,
    }),
  ];
  return { costPaise: plan.cogsPaise, allocations: plan.allocations, statements };
}
