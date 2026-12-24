const COMPONENTS = ['cgst', 'sgst', 'igst', 'cess'];

const held = reason => ({ status: 'held', reason, reversals: [] });

function validEvidence(evidence, sourceLine) {
  return evidence &&
    typeof evidence.purchaseInvoiceId === 'string' && evidence.purchaseInvoiceId.length > 0 &&
    evidence.purchaseInvoiceId === sourceLine.purchaseInvoiceId &&
    (evidence.purchaseLineId === sourceLine.id) &&
    typeof evidence.gstr3bPeriod === 'string' && evidence.gstr3bPeriod.length > 0 &&
    typeof evidence.gstr3bFiledAt === 'string' && evidence.gstr3bFiledAt.length > 0 &&
    ((typeof evidence.gstr2bReference === 'string' && evidence.gstr2bReference.length > 0) ||
      (typeof evidence.itcLedgerReference === 'string' && evidence.itcLedgerReference.length > 0)) &&
    typeof evidence.reviewerId === 'string' && evidence.reviewerId.length > 0 &&
    typeof evidence.reviewedAt === 'string' && evidence.reviewedAt.length > 0;
}

/**
 * Plan the inventory component of an s.17(5)(h) write-off reversal.
 * All money is integer paise and all quantity is integer milli-units. This is
 * deliberately a pure policy: the caller must persist the evidence and the
 * reversal atomically with the stock and ledger write.
 */
export function planInventoryWriteoffItc({ companyId, claimStatus, evidence, sourceLines, lots }) {
  if (!companyId || !Array.isArray(sourceLines) || sourceLines.length === 0 ||
      !Array.isArray(lots) || lots.length === 0) return held('invalid_source');
  if (claimStatus === 'unknown' || claimStatus === 'disputed') return held('claim_status_requires_review');
  if (claimStatus !== 'claimed' && claimStatus !== 'not_claimed') return held('invalid_claim_status');

  const lines = new Map();
  for (const line of sourceLines) {
    if (!line || typeof line.id !== 'string' || lines.has(line.id) || line.companyId !== companyId ||
        typeof line.purchaseInvoiceId !== 'string' || typeof line.productId !== 'string' || !line.productId ||
        !Number.isSafeInteger(line.quantityMilli) || line.quantityMilli <= 0 ||
        !Number.isSafeInteger(line.returnedMilli ?? 0) || (line.returnedMilli ?? 0) < 0 ||
        !Number.isSafeInteger(line.previouslyWrittenOffMilli ?? 0) || (line.previouslyWrittenOffMilli ?? 0) < 0 ||
        !line.itcPaise || !line.reversedPaise) return held('invalid_source_line');
    for (const component of COMPONENTS) {
      if (!Number.isSafeInteger(line.itcPaise[component]) || line.itcPaise[component] < 0 ||
          !Number.isSafeInteger(line.reversedPaise[component]) || line.reversedPaise[component] < 0 ||
          line.reversedPaise[component] > line.itcPaise[component]) return held('invalid_itc_amount');
    }
    const evidenceForLine = evidence?.[line.id] ?? evidence;
    if (!validEvidence(evidenceForLine, line)) return held('filed_itc_evidence_required');
    lines.set(line.id, line);
  }
  if (claimStatus === 'not_claimed') return { status: 'ready', reversals: [] };

  const quantities = new Map();
  const seenLotIds = new Set();
  for (const lot of lots) {
    if (!lot || lot.companyId !== companyId || typeof lot.productId !== 'string' ||
        !((typeof lot.id === 'string' && lot.id.length > 0) ||
          (Number.isSafeInteger(lot.id) && lot.id > 0)) || seenLotIds.has(String(lot.id)) ||
        !Number.isSafeInteger(lot.quantityMilli) || lot.quantityMilli <= 0) {
      return held('invalid_lot_source');
    }
    seenLotIds.add(String(lot.id));
    const line = lines.get(lot.sourceLineId);
    if (!line || (line.productId != null && lot.productId !== line.productId)) return held('lot_source_line_mismatch');
    const combinedQuantity = (quantities.get(line.id) ?? 0) + lot.quantityMilli;
    if (!Number.isSafeInteger(combinedQuantity)) return held('writeoff_quantity_overflow');
    quantities.set(line.id, combinedQuantity);
  }

  const reversals = [];
  for (const [sourceLineId, quantityMilli] of quantities) {
    const line = lines.get(sourceLineId);
    const quantityAvailable = line.quantityMilli - (line.returnedMilli ?? 0) - (line.previouslyWrittenOffMilli ?? 0);
    if (!Number.isSafeInteger(quantityAvailable) || quantityAvailable < 0 || quantityMilli > quantityAvailable) {
      return held('writeoff_quantity_exceeds_source_line');
    }
    const componentsPaise = {};
    const finalQuantity = quantityMilli === quantityAvailable;
    for (const component of COMPONENTS) {
      const remainingPaise = line.itcPaise[component] - line.reversedPaise[component];
      const numerator = BigInt(line.itcPaise[component]) * BigInt(quantityMilli);
      const denominator = BigInt(line.quantityMilli);
      const rounded = Number((numerator + denominator / 2n) / denominator);
      if (!Number.isSafeInteger(rounded)) return held('itc_allocation_overflow');
      componentsPaise[component] = finalQuantity ? remainingPaise : Math.min(remainingPaise, rounded);
    }
    reversals.push({ sourceLineId, quantityMilli, componentsPaise });
  }
  return { status: 'ready', reversals };
}
