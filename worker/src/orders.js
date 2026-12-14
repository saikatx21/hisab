import { parseQuantityMilli, paiseForQuantity, InvalidQuantity } from './quantity.js';

export class InvalidOrder extends Error {
  constructor(message = 'invalid order') {
    super(message);
    this.name = 'InvalidOrder';
  }
}

function validDate(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const [year, month, day] = value.split('-').map(Number);
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
}

function positiveId(value) {
  return Number.isSafeInteger(value) && value > 0;
}

export function normalizeOrderDraft(value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new InvalidOrder('order body must be an object');
  const orderType = value.order_type;
  if (orderType !== 'sale' && orderType !== 'purchase') throw new InvalidOrder('order_type must be sale or purchase');
  const documentKind = value.document_kind ?? 'order';
  if (!['order', 'estimate', 'proforma_invoice'].includes(documentKind)) {
    throw new InvalidOrder('document_kind must be order, estimate, or proforma_invoice');
  }
  if (documentKind !== 'order' && orderType !== 'sale') {
    throw new InvalidOrder('estimates and proforma invoices must be sale-side documents');
  }
  if (!validDate(value.order_date)) throw new InvalidOrder('order_date must be a valid YYYY-MM-DD date');
  if (value.delivery_date != null && !validDate(value.delivery_date)) {
    throw new InvalidOrder('delivery_date must be a valid YYYY-MM-DD date');
  }
  if (value.delivery_date && value.delivery_date < value.order_date) {
    throw new InvalidOrder('delivery_date cannot be before order_date');
  }
  if (!positiveId(value.party_id)) throw new InvalidOrder('party_id must be a positive integer');
  if (typeof value.client_ref !== 'string' || value.client_ref.trim().length < 1 || value.client_ref.length > 128) {
    throw new InvalidOrder('client_ref must contain 1-128 characters');
  }
  if (!Array.isArray(value.lines) || value.lines.length < 1 || value.lines.length > 100) {
    throw new InvalidOrder('order must contain 1-100 lines');
  }

  let total = 0n;
  const lines = value.lines.map((line, index) => {
    if (!line || typeof line !== 'object' || Array.isArray(line)) throw new InvalidOrder(`line ${index + 1} must be an object`);
    const productId = typeof line.product_id === 'string' ? line.product_id.trim() : '';
    if (productId.length < 1 || productId.length > 128) throw new InvalidOrder(`line ${index + 1} has an invalid product_id`);
    if (!Number.isSafeInteger(line.unit_price_paise) || line.unit_price_paise < 0) {
      throw new InvalidOrder(`line ${index + 1} unit_price_paise must be a non-negative safe integer`);
    }
    let quantityMilli;
    let lineTotalPaise;
    try {
      quantityMilli = parseQuantityMilli(line.quantity, { allowZero: false, maxMilli: 100_000_000_000 });
      lineTotalPaise = paiseForQuantity(line.unit_price_paise, quantityMilli);
    } catch (error) {
      if (error instanceof InvalidQuantity) throw new InvalidOrder(`line ${index + 1}: ${error.message}`);
      throw error;
    }
    total += BigInt(lineTotalPaise);
    if (total > BigInt(Number.MAX_SAFE_INTEGER)) throw new InvalidOrder('order total exceeds the safe integer range');
    return {
      lineNo: index + 1,
      productId,
      quantityMilli,
      unitPricePaise: line.unit_price_paise,
      lineTotalPaise,
    };
  });

  return {
    orderType,
    documentKind,
    orderDate: value.order_date,
    deliveryDate: value.delivery_date ?? null,
    partyId: value.party_id,
    clientRef: value.client_ref.trim(),
    lines,
    totalPaise: Number(total),
  };
}
