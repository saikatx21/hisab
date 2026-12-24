const MAX_SAFE_PAISE = Number.MAX_SAFE_INTEGER;

function validateCandidate(label, candidate) {
  if (candidate == null) return null;
  if (!Number.isSafeInteger(candidate) || candidate < 0 || candidate > MAX_SAFE_PAISE) {
    throw new TypeError(`${label} must be a non-negative safe integer in paise`);
  }
  return candidate;
}

/**
 * Resolve the approved provisional inventory cost for one GRN line.
 * GST is deliberately absent: even if supplied by a caller, it cannot enter
 * inventory cost here. All monetary inputs and outputs are integer paise.
 */
export function resolveGrnCost({
  approvedPo = null,
  deliveryDocument = null,
  lastApprovedInvoice = null,
  ownerApprovedPending = false,
  allowPendingCostSale = false,
} = {}) {
  if (approvedPo !== null && typeof approvedPo !== 'object') {
    throw new TypeError('approvedPo must be an object or null');
  }
  if (approvedPo !== null && typeof approvedPo.quantityWithinOrder !== 'boolean') {
    throw new TypeError('approved PO quantity match must be boolean');
  }
  if (deliveryDocument !== null && typeof deliveryDocument !== 'object') {
    throw new TypeError('deliveryDocument must be an object or null');
  }
  if (lastApprovedInvoice !== null && typeof lastApprovedInvoice !== 'object') {
    throw new TypeError('lastApprovedInvoice must be an object or null');
  }
  if (deliveryDocument !== null && typeof deliveryDocument.ownerApproved !== 'boolean') {
    throw new TypeError('delivery-document owner approval must be boolean');
  }
  if (lastApprovedInvoice !== null && typeof lastApprovedInvoice.ownerApproved !== 'boolean') {
    throw new TypeError('last-invoice owner approval must be boolean');
  }
  if (typeof ownerApprovedPending !== 'boolean' || typeof allowPendingCostSale !== 'boolean') {
    throw new TypeError('GRN approval flags must be boolean');
  }

  if (approvedPo !== null && approvedPo.quantityWithinOrder === false &&
      approvedPo.ownerApprovedOverReceipt !== true) {
    throw new Error('PO over-receipt requires explicit owner approval');
  }
  const poCost = validateCandidate('approved PO unit cost', approvedPo?.unitCostPaise);
  if (poCost !== null && (approvedPo.quantityWithinOrder === true ||
      approvedPo.ownerApprovedOverReceipt === true)) {
    return {
      unitCostPaise: poCost,
      source: 'approved_po',
      estimated: false,
      status: 'ready',
      saleBlocked: false,
    };
  }

  const deliveryCost = validateCandidate('delivery-document unit cost', deliveryDocument?.unitCostPaise);
  if (deliveryCost !== null && deliveryDocument.ownerApproved === true) {
    return {
      unitCostPaise: deliveryCost,
      source: 'delivery_document',
      estimated: false,
      status: 'ready',
      saleBlocked: false,
    };
  }

  const invoiceCost = validateCandidate('last approved invoice unit cost', lastApprovedInvoice?.unitCostPaise);
  if (invoiceCost !== null && lastApprovedInvoice.ownerApproved === true) {
    return {
      unitCostPaise: invoiceCost,
      source: 'last_approved_invoice',
      estimated: true,
      status: 'ready',
      saleBlocked: false,
    };
  }

  if (!ownerApprovedPending) {
    throw new Error('cost-pending receipt requires owner approval');
  }
  return {
    unitCostPaise: 0,
    source: 'cost_pending',
    estimated: false,
    status: 'cost_pending',
    saleBlocked: !allowPendingCostSale,
  };
}

/** Calculate paise from a paise-per-whole-unit rate and integer milli-units. */
export function totalGrnCostPaise(unitCostPaise, quantityMilli) {
  if (!Number.isSafeInteger(unitCostPaise) || unitCostPaise < 0 ||
      !Number.isSafeInteger(quantityMilli) || quantityMilli <= 0 || quantityMilli > 100_000_000) {
    throw new TypeError('unit cost and quantity must be non-negative safe paise and positive milli-units');
  }
  const numerator = BigInt(unitCostPaise) * BigInt(quantityMilli);
  const rounded = (numerator + 500n) / 1000n;
  if (rounded > BigInt(MAX_SAFE_PAISE)) {
    throw new RangeError('GRN line cost exceeds the safe integer paise range');
  }
  return Number(rounded);
}

/**
 * Allocate an approved supplier-invoice price variance without changing old
 * sale vouchers: restate the GRN's still-on-hand FIFO lot and post the sold
 * portion to COGS in the invoice-approval period.
 */
export function allocateGrnInvoiceVariance({
  invoiceCostPaise,
  provisionalCostPaise,
  receivedQtyMilli,
  onHandQtyMilli,
}) {
  if (!Number.isSafeInteger(invoiceCostPaise) || invoiceCostPaise < 0 ||
      !Number.isSafeInteger(provisionalCostPaise) || provisionalCostPaise < 0) {
    throw new TypeError('invoice and provisional cost must be non-negative safe integers in paise');
  }
  if (!Number.isSafeInteger(receivedQtyMilli) || receivedQtyMilli <= 0 || receivedQtyMilli > 100_000_000) {
    throw new TypeError('received quantity must be positive safe milli-units');
  }
  if (!Number.isSafeInteger(onHandQtyMilli) || onHandQtyMilli < 0 || onHandQtyMilli > receivedQtyMilli) {
    throw new TypeError('on-hand quantity must be between zero and received quantity');
  }

  const totalVariancePaise = invoiceCostPaise - provisionalCostPaise;
  const magnitude = BigInt(Math.abs(totalVariancePaise));
  const quantity = BigInt(onHandQtyMilli);
  const received = BigInt(receivedQtyMilli);
  const inventoryMagnitude = (magnitude * quantity + received / 2n) / received;
  const inventoryVariancePaise = Number(totalVariancePaise < 0 ? -inventoryMagnitude : inventoryMagnitude);
  return {
    totalVariancePaise,
    inventoryVariancePaise,
    cogsVariancePaise: totalVariancePaise - inventoryVariancePaise,
  };
}

/** Plan one invoice's next contiguous quantity range against a GRN FIFO line. */
export function planGrnInvoiceMatch({
  receivedQtyMilli,
  alreadyMatchedQtyMilli,
  matchQtyMilli,
  onHandQtyMilli,
  provisionalUnitCostPaise,
  invoiceCostPaise,
}) {
  if (!Number.isSafeInteger(receivedQtyMilli) || receivedQtyMilli <= 0 || receivedQtyMilli > 100_000_000 ||
      !Number.isSafeInteger(alreadyMatchedQtyMilli) || alreadyMatchedQtyMilli < 0 ||
      alreadyMatchedQtyMilli > receivedQtyMilli ||
      !Number.isSafeInteger(matchQtyMilli) || matchQtyMilli <= 0 ||
      matchQtyMilli > receivedQtyMilli - alreadyMatchedQtyMilli) {
    throw new RangeError('invoice match quantity exceeds the unbilled GRN quantity');
  }
  if (!Number.isSafeInteger(onHandQtyMilli) || onHandQtyMilli < 0 || onHandQtyMilli > receivedQtyMilli) {
    throw new RangeError('on-hand GRN quantity must be between zero and received quantity');
  }
  validateCandidate('provisional GRN unit cost', provisionalUnitCostPaise);
  validateCandidate('invoice line cost', invoiceCostPaise);

  const matchedStartQtyMilli = alreadyMatchedQtyMilli;
  const matchedEndQtyMilli = matchedStartQtyMilli + matchQtyMilli;
  const soldPrefixQtyMilli = receivedQtyMilli - onHandQtyMilli;
  const matchedOnHandQtyMilli = Math.max(0,
    Math.min(matchedEndQtyMilli, receivedQtyMilli) - Math.max(matchedStartQtyMilli, soldPrefixQtyMilli));
  const provisionalCostPaise = totalGrnCostPaise(provisionalUnitCostPaise, matchedEndQtyMilli) -
    (matchedStartQtyMilli === 0 ? 0 : totalGrnCostPaise(provisionalUnitCostPaise, matchedStartQtyMilli));
  const variance = allocateGrnInvoiceVariance({
    invoiceCostPaise,
    provisionalCostPaise,
    receivedQtyMilli: matchQtyMilli,
    onHandQtyMilli: matchedOnHandQtyMilli,
  });
  return {
    matchedStartQtyMilli,
    matchedEndQtyMilli,
    matchedOnHandQtyMilli,
    provisionalCostPaise,
    ...variance,
  };
}
