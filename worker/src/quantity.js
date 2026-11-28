/** Fixed-scale quantity arithmetic. Persist quantities as integer milli-units. */
export const QUANTITY_SCALE = 1000;

export class InvalidQuantity extends Error {
  constructor(message = 'quantity must be a non-negative value with at most 3 decimal places') {
    super(message);
    this.name = 'InvalidQuantity';
  }
}

/** Parse a user/API quantity to an exact integer number of milli-units. */
export function parseQuantityMilli(value, { allowZero = true, maxMilli = 2_000_000_000 } = {}) {
  if ((typeof value !== 'number' && typeof value !== 'string') ||
      (typeof value === 'number' && !Number.isFinite(value))) {
    throw new InvalidQuantity();
  }
  const text = String(value).trim();
  const match = /^(0|[1-9]\d*)(?:\.(\d{1,3}))?$/.exec(text);
  if (!match) throw new InvalidQuantity();
  const fraction = (match[2] ?? '').padEnd(3, '0');
  const milliBig = BigInt(match[1]) * 1000n + BigInt(fraction || '0');
  if (milliBig > BigInt(maxMilli) || (!allowZero && milliBig === 0n)) {
    throw new InvalidQuantity(allowZero
      ? `quantity must be from 0 through ${maxMilli / QUANTITY_SCALE} with at most 3 decimal places`
      : `quantity must be positive and at most ${maxMilli / QUANTITY_SCALE} with at most 3 decimal places`);
  }
  return Number(milliBig);
}

/** Convert internal milli-units to a JSON number at the API boundary only. */
export function quantityFromMilli(milli) {
  if (!Number.isSafeInteger(milli)) throw new InvalidQuantity('stored quantity is outside the safe integer range');
  return milli / QUANTITY_SCALE;
}

/** Exact quantity display text with trailing fractional zeroes removed. */
export function quantityTextFromMilli(milli) {
  if (!Number.isSafeInteger(milli)) throw new InvalidQuantity('stored quantity is outside the safe integer range');
  const whole = Math.trunc(milli / QUANTITY_SCALE);
  const fraction = Math.abs(milli % QUANTITY_SCALE);
  return fraction === 0 ? String(whole) : `${whole}.${String(fraction).padStart(3, '0').replace(/0+$/, '')}`;
}

/** Multiply integer paise per unit by milli-units, rounding once to paise. */
export function paiseForQuantity(unitPaise, quantityMilli) {
  if (!Number.isSafeInteger(unitPaise) || unitPaise < 0 ||
      !Number.isSafeInteger(quantityMilli) || quantityMilli < 0) {
    throw new InvalidQuantity('unit price and quantity must be non-negative safe integers');
  }
  const rounded = (BigInt(unitPaise) * BigInt(quantityMilli) + 500n) / 1000n;
  if (rounded > BigInt(Number.MAX_SAFE_INTEGER)) throw new InvalidQuantity('extended stock value exceeds the safe integer range');
  return Number(rounded);
}
