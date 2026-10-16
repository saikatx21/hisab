import { divRound } from "./gst.js";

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

async function stockScope(db, companyId, alias = '') {
  if (!companyId) return { sql: '1 = 1', binds: [] };
  try {
    const { results } = await db.prepare('PRAGMA table_info(stock_lots)').all();
    if (results.some(column => column.name === 'company_id')) {
      return { sql: `${alias ? `${alias}.` : ''}company_id = ?`, binds: [companyId] };
    }
  } catch { /* legacy/unit fixtures may not expose PRAGMA */ }
  return { sql: '1 = 1', binds: [] };
}

async function productScope(db, companyId, alias = '') {
  if (!companyId) return { sql: '1 = 1', binds: [] };
  try {
    const { results } = await db.prepare('PRAGMA table_info(products)').all();
    if (results.some(column => column.name === 'company_id')) {
      return { sql: `${alias ? `${alias}.` : ''}company_id = ?`, binds: [companyId] };
    }
  } catch { /* simplified report fixtures may not implement PRAGMA */ }
  return { sql: '1 = 1', binds: [] };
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
export async function planConsume(db, item, qty, { companyId = null } = {}) {
  if (item.kind === 'service') {
    // A service has nothing to deplete and no cost of goods. One early return
    // here is why no caller downstream needs to know the difference, and why
    // a service line can never trip an oversell check.
    return { allocations: [], cogsPaise: 0, statements: [] };
  }

  const scope = await stockScope(db, companyId, 'l');
  const updateScope = await stockScope(db, companyId);
  const { results: lots } = await db
    .prepare(
      `SELECT id, qty_remaining, cost_remaining_paise
         FROM stock_lots l
         WHERE product_id = ? AND qty_remaining > 0 AND ${scope.sql}
        ORDER BY received_at, id`   // this ordering is the FIFO queue
    )
    .bind(item.id, ...scope.binds)
    .all();

  const available = lots.reduce((s, l) => s + l.qty_remaining, 0);
  if (available < qty) throw new InsufficientStock(item.id, qty, available);

  const allocations = [];
  const statements = [];
  let need = qty;
  let cogsPaise = 0;

  for (const lot of lots) {
    if (need === 0) break;

    const take = Math.min(need, lot.qty_remaining);

    // Taking the whole lot takes the whole remaining cost. Computing it as a
    // proportion instead could round to a paisa less and strand it in a lot
    // with zero quantity, where it would sit in the stock valuation forever.
    const cost = take === lot.qty_remaining
      ? lot.cost_remaining_paise
      : divRound(lot.cost_remaining_paise * take, lot.qty_remaining);

    allocations.push({ lotId: lot.id, qty: take, costPaise: cost });

    // Unguarded subtraction, deliberately: the CHECK constraints on
    // stock_lots (qty_remaining >= 0, cost_remaining_paise >= 0) are the
    // concurrency control.
    //
    // The SELECT above runs before the batch opens, so two tills selling the
    // last units of an item can both see the same lots and both pass the
    // availability check. The loser's subtraction then drives a remainder
    // negative, the CHECK fires, and the whole batch rolls back — so no sale,
    // no stock movement, no ledger entry, and the caller reports a conflict.
    //
    // A `WHERE qty_remaining >= ?` guard would be worse: the UPDATE would match
    // no rows and succeed silently, committing a sale that never moved stock.
    // An error that rolls everything back is the safe failure here.
    statements.push(
      db.prepare(
        `UPDATE stock_lots
            SET qty_remaining = qty_remaining - ?,
                cost_remaining_paise = cost_remaining_paise - ?
          WHERE id = ? AND ${updateScope.sql}`
      ).bind(take, cost, lot.id, ...updateScope.binds)
    );

    cogsPaise += cost;
    need -= take;
  }

  return { allocations, cogsPaise, statements };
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
export async function planPurchaseReturn(db, purchaseLineId, qty, debitNoteRef, { companyId = null } = {}) {
  if (!Number.isSafeInteger(purchaseLineId) || purchaseLineId <= 0 ||
      !Number.isSafeInteger(qty) || qty <= 0 ||
      typeof debitNoteRef !== 'string' || debitNoteRef.length === 0) {
    throw new PurchaseReturnRejection(
      'purchaseLineId, qty and debitNoteRef must be valid positive values'
    );
  }

  const scope = await stockScope(db, companyId, 'l');
  const updateScope = await stockScope(db, companyId);
  const { results: lots } = await db.prepare(`
      SELECT id, product_id, purchase_line_id, qty_remaining, cost_remaining_paise
        FROM stock_lots l
       WHERE purchase_line_id = ? AND qty_remaining > 0 AND ${scope.sql}
       ORDER BY received_at, id
    `).bind(purchaseLineId, ...scope.binds).all();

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

    statements.push(
      db.prepare(`
        INSERT INTO purchase_return_allocations
          (debit_note_line_id, purchase_line_id, lot_id, qty, cost_paise, mode)
        SELECT (SELECT id FROM purchase_debit_note_lines
                 WHERE note_ref = ? AND purchase_line_id = ?), ?, ?, 0, 0, 'original_lot'
         WHERE NOT EXISTS (
            SELECT 1 FROM stock_lots l
             WHERE id = ? AND purchase_line_id = ? AND ${updateScope.sql}
              AND qty_remaining = ? AND cost_remaining_paise = ?
         )
       `).bind(
         debitNoteRef, purchaseLineId, purchaseLineId, lot.id,
         lot.id, purchaseLineId, lot.qty_remaining, lot.cost_remaining_paise,
         ...scope.binds,
       ),
      db.prepare(`
        UPDATE stock_lots
           SET qty_remaining = qty_remaining - ?,
               cost_remaining_paise = cost_remaining_paise - ?
          WHERE id = ? AND purchase_line_id = ? AND ${updateScope.sql}
      `).bind(take, cost, lot.id, purchaseLineId, ...updateScope.binds),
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
export async function stockReport(db, { companyId = null } = {}) {
  const lotScope = await stockScope(db, companyId, 'l');
  const itemScope = await productScope(db, companyId, 'p');
  const { results } = await db
    .prepare(
      `SELECT p.id, p.name, p.unit, p.tax_code,
              COALESCE(SUM(l.qty_remaining), 0)        AS qty,
              COALESCE(SUM(l.cost_remaining_paise), 0) AS value_paise
         FROM products p
         LEFT JOIN stock_lots l ON l.product_id = p.id AND ${lotScope.sql}
         WHERE p.kind = 'good' AND ${itemScope.sql}
         GROUP BY p.id
         ORDER BY p.name`
     )
     .bind(...lotScope.binds, ...itemScope.binds).all();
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
export function lotInsert(db, { productId, qty, costPaise, receivedAt = null, linkPurchaseLine = false, companyId = null }) {
  const purchaseLine = linkPurchaseLine ? '(SELECT MAX(id) FROM purchase_lines)' : 'NULL';
  const companyColumn = companyId === null ? '' : ', company_id';
  const companyValue = companyId === null ? '' : ', ?';
  return db.prepare(
    `INSERT INTO stock_lots
       (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise,
        purchase_line_id, received_at${companyColumn})
     VALUES (?, ?, ?, ?, ?, ${purchaseLine}, COALESCE(?, CURRENT_TIMESTAMP)${companyValue})`
  ).bind(productId, qty, qty, costPaise, costPaise, receivedAt,
    ...(companyId === null ? [] : [companyId]));
}
