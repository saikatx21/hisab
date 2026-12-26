import { divRound } from "./gst.js";
import { totalGrnCostPaise } from './grn-cost.js';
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

export class CostPendingStock extends InsufficientStock {
  constructor(productId, wanted, available) {
    super(productId, wanted, available);
    this.name = 'CostPendingStock';
    this.message = `stock cost is pending for ${productId}; approve its cost or record an owner sale override`;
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
  let lots;
  try {
    ({ results: lots } = await db
      .prepare(
        `SELECT id, qty_in_milli, qty_remaining_milli, cost_remaining_paise,
                received_at, cost_pending, grn_line_id
           FROM stock_lots
          WHERE product_id = ?${companyWhere}${locationWhere} AND qty_remaining_milli > 0
          ORDER BY received_at, id`
      )
      .bind(...binds)
      .all());
  } catch (error) {
    // A pre-0102 database cannot contain cost-pending lots. Keep existing
    // Worker routes readable while deployment migration catches up.
    if (!/no such column: (?:cost_pending|grn_line_id)/i.test(error?.message ?? '')) throw error;
    ({ results: lots } = await db
      .prepare(
        `SELECT id, qty_in_milli, qty_remaining_milli, cost_remaining_paise, received_at
           FROM stock_lots
          WHERE product_id = ?${companyWhere}${locationWhere} AND qty_remaining_milli > 0
          ORDER BY received_at, id`
      )
      .bind(...binds)
      .all());
    lots = lots.map(lot => ({ ...lot, cost_pending: 0, grn_line_id: null }));
  }

  const grnLineIds = [...new Set(lots.map(lot => lot.grn_line_id).filter(Number.isSafeInteger))];
  if (grnLineIds.length > 0) {
    const companyClause = companyId === null ? '' : ' AND gl.company_id = ?';
    const bindings = companyId === null ? grnLineIds : [...grnLineIds, companyId];
    let sourceRows;
    try {
      ({ results: sourceRows } = await db.prepare(`
        SELECT gl.id AS grn_line_id, gl.quantity_milli, gl.unit_cost_paise,
               m.matched_start_qty_milli, m.matched_quantity_milli, m.invoice_cost_paise
          FROM goods_receipt_lines gl
          LEFT JOIN grn_invoice_matches m
            ON m.company_id = gl.company_id AND m.grn_line_id = gl.id
         WHERE gl.id IN (${grnLineIds.map(() => '?').join(',')})${companyClause}
         ORDER BY gl.id, m.matched_start_qty_milli
      `).bind(...bindings).all());
    } catch (error) {
      // A deployment may have migration 0102 active before 0103; all such
      // receipts still have one provisional cost segment until matching lands.
      if (!/no such table: grn_invoice_matches/i.test(error?.message ?? '')) throw error;
      ({ results: sourceRows } = await db.prepare(`
        SELECT gl.id AS grn_line_id, gl.quantity_milli, gl.unit_cost_paise,
               NULL AS matched_start_qty_milli, NULL AS matched_quantity_milli,
               NULL AS invoice_cost_paise
          FROM goods_receipt_lines gl
         WHERE gl.id IN (${grnLineIds.map(() => '?').join(',')})${companyClause}
      `).bind(...bindings).all());
    }
    const segmentsByLine = new Map();
    for (const source of sourceRows) {
      const entry = segmentsByLine.get(source.grn_line_id) ?? { source, segments: [] };
      if (source.matched_start_qty_milli != null) {
        entry.segments.push({
          startQtyMilli: source.matched_start_qty_milli,
          quantityMilli: source.matched_quantity_milli,
          costPaise: source.invoice_cost_paise,
        });
      }
      segmentsByLine.set(source.grn_line_id, entry);
    }
    for (const lot of lots) {
      const entry = segmentsByLine.get(lot.grn_line_id);
      if (!entry || entry.source.quantity_milli !== lot.qty_in_milli) continue;
      const matchedQty = entry.segments.reduce((sum, segment) => sum + segment.quantityMilli, 0);
      if (matchedQty < entry.source.quantity_milli) {
        const baseStart = matchedQty;
        const baseCost = totalGrnCostPaise(entry.source.unit_cost_paise, entry.source.quantity_milli) -
          (baseStart === 0 ? 0 : totalGrnCostPaise(entry.source.unit_cost_paise, baseStart));
        entry.segments.push({
          startQtyMilli: baseStart,
          quantityMilli: entry.source.quantity_milli - baseStart,
          costPaise: baseCost,
        });
      }
      lot.grn_cost_segments = entry.segments;
    }
  }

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
    if (lot.cost_pending === 1 || lot.cost_pending === true) {
      throw new CostPendingStock(item.id, quantityFromMilli(requestedMilli), quantityFromMilli(available));
    }

    const take = Math.min(need, lot.qty_remaining_milli);

    // Taking the whole lot takes the whole remaining cost. Computing it as a
    // proportion instead could round to a paisa less and strand it in a lot
    // with zero quantity, where it would sit in the stock valuation forever.
    const soldPrefixQtyMilli = Number.isSafeInteger(lot.qty_in_milli)
      ? lot.qty_in_milli - lot.qty_remaining_milli
      : null;
    const cost = Array.isArray(lot.grn_cost_segments)
      ? grnCostForRange(lot.grn_cost_segments, soldPrefixQtyMilli, take)
      : take === lot.qty_remaining_milli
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

function grnCostForRange(segments, startQtyMilli, requestedMilli) {
  if (!Number.isSafeInteger(startQtyMilli) || startQtyMilli < 0 ||
      !Number.isSafeInteger(requestedMilli) || requestedMilli <= 0) {
    throw new TypeError('GRN FIFO cost range is invalid');
  }
  const endQtyMilli = startQtyMilli + requestedMilli;
  if (!Number.isSafeInteger(endQtyMilli)) throw new RangeError('GRN FIFO quantity exceeds safe range');
  let coveredMilli = 0;
  let totalPaise = 0;
  for (const segment of segments) {
    if (!Number.isSafeInteger(segment.startQtyMilli) || segment.startQtyMilli < 0 ||
        !Number.isSafeInteger(segment.quantityMilli) || segment.quantityMilli <= 0 ||
        !Number.isSafeInteger(segment.costPaise) || segment.costPaise < 0) {
      throw new TypeError('GRN FIFO cost segment is invalid');
    }
    const segmentEnd = segment.startQtyMilli + segment.quantityMilli;
    const overlapStart = Math.max(startQtyMilli, segment.startQtyMilli);
    const overlapEnd = Math.min(endQtyMilli, segmentEnd);
    if (overlapEnd <= overlapStart) continue;
    const beforeQty = overlapStart - segment.startQtyMilli;
    const afterQty = overlapEnd - segment.startQtyMilli;
    const costAt = quantity => quantity === segment.quantityMilli
      ? segment.costPaise
      : Number((BigInt(segment.costPaise) * BigInt(quantity) + BigInt(segment.quantityMilli) / 2n) /
        BigInt(segment.quantityMilli));
    const segmentCost = costAt(afterQty) - costAt(beforeQty);
    if (!Number.isSafeInteger(totalPaise + segmentCost)) {
      throw new RangeError('GRN FIFO cost exceeds safe integer paise range');
    }
    totalPaise += segmentCost;
    coveredMilli += overlapEnd - overlapStart;
  }
  if (coveredMilli !== requestedMilli) throw new Error('GRN FIFO cost segments do not cover the sale range');
  return totalPaise;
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

  let sourceLine = null;
  try {
    sourceLine = await db.prepare(`
      SELECT pl.grn_line_id, m.matched_start_qty_milli, m.matched_quantity_milli,
             m.invoice_cost_paise
        FROM purchase_lines pl
        LEFT JOIN grn_invoice_matches m
          ON m.purchase_line_id = pl.id AND m.company_id = (SELECT company_id FROM purchases WHERE id = pl.purchase_id)
       WHERE pl.id = ?${companyId === null ? '' : ' AND EXISTS (SELECT 1 FROM purchases p WHERE p.id = pl.purchase_id AND p.company_id = ?)'}
    `).bind(...(companyId === null ? [purchaseLineId] : [purchaseLineId, companyId])).first();
  } catch (error) {
    // Before migration 0103, ordinary purchase lines have no GRN link.
    if (!/no such (?:column: pl\.grn_line_id|table: grn_invoice_matches)/i.test(error?.message ?? '')) throw error;
  }
  if (sourceLine?.grn_line_id != null) {
    const companyWhere = companyId === null ? '' : ' AND company_id = ?';
    const binds = companyId === null ? [sourceLine.grn_line_id] : [sourceLine.grn_line_id, companyId];
    const lot = await db.prepare(`
      SELECT id, product_id, qty_in_milli, qty_remaining_milli,
             qty_remaining, cost_remaining_paise
        FROM stock_lots
       WHERE grn_line_id = ?${companyWhere}
       ORDER BY received_at, id LIMIT 1
    `).bind(...binds).first();
    if (!lot || !Number.isSafeInteger(lot.qty_in_milli) || lot.qty_in_milli <= 0 ||
        !Number.isSafeInteger(lot.qty_remaining_milli) || lot.qty_remaining_milli < 0 ||
        lot.qty_remaining_milli > lot.qty_in_milli ||
        !Number.isSafeInteger(lot.cost_remaining_paise) || lot.cost_remaining_paise < 0 ||
        !Number.isSafeInteger(sourceLine.matched_start_qty_milli) ||
        !Number.isSafeInteger(sourceLine.matched_quantity_milli) ||
        !Number.isSafeInteger(sourceLine.invoice_cost_paise)) {
      throw new PurchaseReturnRejection('invalid GRN-linked supplier return source');
    }
    const returned = await db.prepare(`
      SELECT COALESCE(SUM(qty), 0) AS qty
        FROM purchase_return_allocations WHERE lot_id = ?
    `).bind(lot.id).first();
    const returnedForLine = await db.prepare(`
      SELECT COALESCE(SUM(qty), 0) AS qty
        FROM purchase_return_allocations WHERE lot_id = ? AND purchase_line_id = ?
    `).bind(lot.id, purchaseLineId).first();
    const priorReturnQtyMilli = Number(returned?.qty) * 1000;
    const lineReturnQtyMilli = Number(returnedForLine?.qty) * 1000;
    const soldPrefixQtyMilli = lot.qty_in_milli - lot.qty_remaining_milli - priorReturnQtyMilli;
    const segmentStart = sourceLine.matched_start_qty_milli;
    const segmentEnd = segmentStart + sourceLine.matched_quantity_milli;
    const soldInSegment = Math.max(0, Math.min(segmentEnd, soldPrefixQtyMilli) - segmentStart);
    const availableMilli = sourceLine.matched_quantity_milli - soldInSegment - lineReturnQtyMilli;
    if (!Number.isSafeInteger(priorReturnQtyMilli) || priorReturnQtyMilli < 0 ||
        !Number.isSafeInteger(lineReturnQtyMilli) || lineReturnQtyMilli < 0 ||
        availableMilli < qty * 1000 || lot.qty_remaining_milli < qty * 1000) {
      throw new PurchaseReturnRejection(
        `insufficient on-hand stock for matched purchase line ${purchaseLineId}: wanted ${qty}, have ${Math.max(0, Math.floor(availableMilli / 1000))}`
      );
    }
    const returnStart = segmentStart + soldInSegment + lineReturnQtyMilli;
    const costPaise = grnCostForRange([{
      startQtyMilli: segmentStart,
      quantityMilli: sourceLine.matched_quantity_milli,
      costPaise: sourceLine.invoice_cost_paise,
    }], returnStart, qty * 1000);
    if (costPaise > lot.cost_remaining_paise) {
      throw new PurchaseReturnRejection('matched invoice return cost exceeds the GRN lot carrying value');
    }
    const companyClause = companyId === null ? '' : ' AND company_id = ?';
    const companyBinds = companyId === null ? [] : [companyId];
    const identityColumn = 'grn_line_id';
    const allocations = [{ lotId: lot.id, purchaseLineId, qty, costPaise }];
    const statements = [
      db.prepare(`
        INSERT INTO purchase_return_allocations
          (debit_note_line_id, purchase_line_id, lot_id, qty, cost_paise, mode)
        SELECT (SELECT id FROM purchase_debit_note_lines WHERE note_ref = ? AND purchase_line_id = ?),
               ?, ?, 0, 0, 'original_lot'
         WHERE NOT EXISTS (
           SELECT 1 FROM stock_lots WHERE id = ? AND ${identityColumn} = ?${companyClause}
             AND qty_remaining = ? AND qty_remaining_milli = ? AND cost_remaining_paise = ?
         )
      `).bind(debitNoteRef, purchaseLineId, purchaseLineId, lot.id, lot.id,
        sourceLine.grn_line_id, ...companyBinds, lot.qty_remaining, lot.qty_remaining_milli,
        lot.cost_remaining_paise),
      db.prepare(`
        UPDATE stock_lots
           SET qty_remaining = (qty_remaining_milli - ?) / 1000,
               qty_remaining_milli = qty_remaining_milli - ?,
               cost_remaining_paise = cost_remaining_paise - ?
         WHERE id = ? AND ${identityColumn} = ?${companyClause}
           AND qty_remaining = ? AND qty_remaining_milli = ? AND cost_remaining_paise = ?
      `).bind(qty * 1000, qty * 1000, costPaise, lot.id, sourceLine.grn_line_id, ...companyBinds,
        lot.qty_remaining, lot.qty_remaining_milli, lot.cost_remaining_paise),
    ];
    return { allocations, costPaise, statements };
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
  grnLineId = null, costPending = false,
}) {
  const qtyMilli = parseQuantityMilli(qty, { allowZero: false, maxMilli: 100_000_000 });
  if (grnLineId !== null && (!Number.isSafeInteger(grnLineId) || grnLineId <= 0)) {
    throw new TypeError('grnLineId must be a positive safe integer or null');
  }
  if (typeof costPending !== 'boolean' || (costPending && grnLineId === null)) {
    throw new TypeError('costPending requires a linked GRN line and a boolean value');
  }
  const purchaseLine = linkPurchaseLine ? '(SELECT MAX(id) FROM purchase_lines)' : 'NULL';
  const companyColumn = companyId === null ? '' : ', company_id';
  const companyValue = companyId === null ? '' : ', ?';
  const locationColumn = locationId === null ? '' : ', location_id';
  const locationValue = locationId === null ? '' : ', ?';
  const grnColumn = grnLineId === null && !costPending ? '' : ', grn_line_id, cost_pending';
  const grnValue = grnLineId === null && !costPending ? '' : ', ?, ?';
  const binds = [productId, qty, qty, qtyMilli, qtyMilli, costPaise, costPaise, receivedAt];
  if (companyId !== null) binds.push(companyId);
  if (locationId !== null) binds.push(locationId);
  if (grnLineId !== null || costPending) binds.push(grnLineId, costPending ? 1 : 0);
  return db.prepare(
    `INSERT INTO stock_lots
       (product_id, qty_in, qty_remaining, qty_in_milli, qty_remaining_milli,
        cost_in_paise, cost_remaining_paise,
         purchase_line_id, received_at${companyColumn}${locationColumn}${grnColumn})
     VALUES (?, ?, ?, ?, ?, ?, ?, ${purchaseLine}, COALESCE(?, CURRENT_TIMESTAMP)${companyValue}${locationValue}${grnValue})`
  ).bind(...binds);
}

/** Insert a lot whose GRN source row is created earlier in the same D1 batch. */
export function grnLotInsert(db, {
  productId,
  qtyMilli,
  costPaise,
  receivedAt,
  companyId,
  locationId,
  goodsReceiptClientRef,
  lineNo,
  costPending = false,
}) {
  if (typeof productId !== 'string' || productId.length === 0 ||
      !Number.isSafeInteger(qtyMilli) || qtyMilli <= 0 || qtyMilli > 100_000_000 ||
      !Number.isSafeInteger(costPaise) || costPaise < 0 ||
      typeof companyId !== 'string' || companyId.length === 0 ||
      typeof locationId !== 'string' || locationId.length === 0 ||
      typeof goodsReceiptClientRef !== 'string' || goodsReceiptClientRef.length === 0 ||
      !Number.isSafeInteger(lineNo) || lineNo <= 0 || typeof costPending !== 'boolean') {
    throw new TypeError('GRN stock lot identity, quantity, cost, and scope are invalid');
  }
  if (costPending && costPaise !== 0) {
    throw new TypeError('cost-pending GRN stock must have zero provisional cost');
  }
  const qty = quantityFromMilli(qtyMilli);
  return db.prepare(`
    INSERT INTO stock_lots
      (product_id, qty_in, qty_remaining, qty_in_milli, qty_remaining_milli,
       cost_in_paise, cost_remaining_paise, purchase_line_id, received_at,
       company_id, location_id, grn_line_id, cost_pending)
    VALUES (?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?,
      COALESCE((
        SELECT l.id
          FROM goods_receipt_lines l
          JOIN goods_receipts g ON g.company_id = l.company_id AND g.id = l.goods_receipt_id
         WHERE g.company_id = ? AND g.client_ref = ? AND l.line_no = ?
      ), -1), ?)
  `).bind(
    productId, qty, qty, qtyMilli, qtyMilli, costPaise, costPaise, receivedAt,
    companyId, locationId, companyId, goodsReceiptClientRef, lineNo, costPending ? 1 : 0,
  );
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
