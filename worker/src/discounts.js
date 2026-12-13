/**
 * Allocate a pre-supply invoice discount across GST lines.
 *
 * Weights are each line's pre-discount taxable value (as selected in the
 * approved transaction-settings contract). Integer paise are allocated by
 * largest remainder, with original row order as the deterministic tie-break.
 * Any row already discounted at line level is capacity-limited; a saturated
 * row's unused share is redistributed across the remaining rows.
 */
export function allocateInvoiceDiscount(lines, invoiceDiscountPaise) {
  if (!Array.isArray(lines) || lines.length === 0 ||
      !Number.isSafeInteger(invoiceDiscountPaise) || invoiceDiscountPaise < 0) {
    throw new TypeError('lines and a non-negative integer invoice discount are required');
  }

  const weights = lines.map((line, index) => {
    const taxable = line?.taxablePaise;
    const lineDiscount = line?.lineDiscountPaise ?? 0;
    if (!Number.isSafeInteger(taxable) || taxable < 0 ||
        !Number.isSafeInteger(lineDiscount) || lineDiscount < 0 || lineDiscount > taxable) {
      throw new TypeError(`line ${index + 1} has invalid taxable or line discount paise`);
    }
    return { index, weight: BigInt(taxable), capacity: taxable - lineDiscount, allocated: 0 };
  });
  const totalCapacity = weights.reduce((sum, row) => sum + BigInt(row.capacity), 0n);
  let remaining = BigInt(invoiceDiscountPaise);
  if (remaining > totalCapacity) throw new RangeError('invoice discount exceeds remaining taxable value');

  while (remaining > 0n) {
    const eligible = weights.filter(row => row.capacity > row.allocated && row.weight > 0n);
    if (eligible.length === 0) throw new RangeError('invoice discount cannot be allocated');
    const weightTotal = eligible.reduce((sum, row) => sum + row.weight, 0n);
    const shares = eligible.map(row => {
      const numerator = remaining * row.weight;
      return { row, floor: numerator / weightTotal, remainder: numerator % weightTotal };
    });
    let floorTotal = shares.reduce((sum, share) => sum + share.floor, 0n);
    let pennies = remaining - floorTotal;
    shares.sort((a, b) => a.remainder === b.remainder
      ? a.row.index - b.row.index
      : a.remainder > b.remainder ? -1 : 1);
    for (const share of shares) {
      if (pennies === 0n) break;
      share.floor += 1n;
      pennies -= 1n;
    }

    let appliedThisRound = 0n;
    for (const share of shares) {
      const available = BigInt(share.row.capacity - share.row.allocated);
      const applied = share.floor < available ? share.floor : available;
      share.row.allocated += Number(applied);
      appliedThisRound += applied;
    }
    if (appliedThisRound === 0n) throw new RangeError('invoice discount cannot be allocated');
    remaining -= appliedThisRound;
    // Restore input order before the next stable allocation round.
    shares.sort((a, b) => a.row.index - b.row.index);
    floorTotal = 0n;
  }

  return weights.map(row => row.allocated);
}
