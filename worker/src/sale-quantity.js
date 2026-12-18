/**
 * Quantities for a same-SKU promotion (for example, buy two and get one).
 * `paidQty` determines the line consideration; `stockQty` is what FIFO and
 * stock consume because every unit is delivered.
 */
export function saleQuantityBreakdown(paidQty, freeQty = 0, maxStockQty = 100_000) {
  if (!Number.isSafeInteger(paidQty) || paidQty <= 0 ||
      !Number.isSafeInteger(freeQty) || freeQty < 0 ||
      !Number.isSafeInteger(maxStockQty) || maxStockQty <= 0) {
    throw new TypeError('paid and free quantities must be valid whole numbers');
  }
  const stockQty = paidQty + freeQty;
  if (!Number.isSafeInteger(stockQty) || stockQty > maxStockQty) {
    throw new RangeError(`total sale quantity must be at most ${maxStockQty}`);
  }
  return { paidQty, freeQty, stockQty };
}
