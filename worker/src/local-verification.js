import { lineTax, invoiceTotals, normalizeStateCode } from './gst.js';
import { allocateInvoiceDiscount } from './discounts.js';
import { parseQuantityMilli } from './quantity.js';
import { saleQuantityBreakdown } from './sale-quantity.js';
import { saleVoucherLines } from './ledger.js';
import { planConsumeLots, InsufficientStock } from './fifo.js';
import { isIsoDate } from './services.js';

const safePaise = value => Number.isSafeInteger(value) && value >= 0;

function parseSnapshot(value, name) {
  const parsed = typeof value === 'string' ? JSON.parse(value) : value;
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new TypeError(`${name} must be an object`);
  return parsed;
}

/** Replay the existing Worker GST and discount rules from an immutable local snapshot. */
export function replayLocalSaleCalculation(sourceJson, calculationJson) {
  const source = parseSnapshot(sourceJson, 'source snapshot');
  const supplied = parseSnapshot(calculationJson, 'calculation snapshot');
  if (!Array.isArray(source.items) || source.items.length < 1 || source.items.length > 200) throw new TypeError('source items must contain 1 to 200 lines');
  if (source.round_off_enabled !== true && source.round_off_enabled !== false) throw new TypeError('round-off choice is required');
  if (!['regular', 'composition', 'unregistered'].includes(source.registration)) throw new TypeError('registration snapshot is invalid');
  if (!safePaise(source.invoice_discount_paise ?? 0)) throw new TypeError('invoice discount must be integer paise');
  if (Array.isArray(source.payments)) {
    const modes = source.payments.map(payment => payment?.payment_mode);
    if (new Set(modes).size !== modes.length) throw new TypeError('duplicate payment modes are ambiguous');
  }
  const sellerState = normalizeStateCode(source.seller_state_code);
  const buyerState = source.place_of_supply == null ? sellerState : normalizeStateCode(source.place_of_supply);
  const lines = source.items.map((item, index) => {
    if (!item || typeof item.id !== 'string' || !['good', 'service'].includes(item.kind) || !safePaise(item.price) || !safePaise(item.discount_paise ?? 0)) throw new TypeError(`source line ${index + 1} is invalid`);
    const quantity = saleQuantityBreakdown(item.qty, item.free_qty ?? 0);
    const qtyMilli = parseQuantityMilli(quantity.stockQty, { allowZero: false, maxMilli: 100_000_000 });
    const taxed = lineTax({ price_paise: item.price, qty: quantity.paidQty, gst_rate_bps: item.gst_rate_bps, price_mode: item.price_mode, discount_paise: item.discount_paise ?? 0 }, { registration: source.registration, sellerState, buyerState, defaultPriceMode: 'inclusive' });
    return { item, qtyMilli, ...taxed };
  });
  const discounts = allocateInvoiceDiscount(lines.map(line => ({ taxablePaise: line.taxable, lineDiscountPaise: 0 })), source.invoice_discount_paise ?? 0);
  const finalLines = lines.map((line, index) => {
    const taxable = line.taxable - discounts[index];
    const local = lineTax({ price_paise: taxable, qty: 1, gst_rate_bps: line.rateBps, price_mode: 'exclusive' }, { registration: source.registration, sellerState, buyerState });
    return { product_id: line.item.id, kind: line.item.kind, quantity_milli: line.qtyMilli, taxable_paise: taxable, cgst_paise: local.cgst, sgst_paise: local.sgst, igst_paise: local.igst };
  });
  const totals = invoiceTotals(finalLines.map(line => ({ taxable: line.taxable_paise, cgst: line.cgst_paise, sgst: line.sgst_paise, igst: line.igst_paise })), { roundOffEnabled: source.round_off_enabled });
  const recalculated = {
    registration: source.registration, place_of_supply: source.place_of_supply ?? null,
    total_paise: totals.total, goods_taxable_paise: finalLines.filter(line => line.kind === 'good').reduce((n, line) => n + line.taxable_paise, 0),
    service_taxable_paise: finalLines.filter(line => line.kind === 'service').reduce((n, line) => n + line.taxable_paise, 0),
    cgst_paise: totals.cgst, sgst_paise: totals.sgst, igst_paise: totals.igst, round_off_paise: totals.roundOff, lines: finalLines,
  };
  const mismatches = [];
  for (const key of Object.keys(recalculated)) {
    if (key === 'lines') {
      if (!Array.isArray(supplied.lines) || supplied.lines.length !== finalLines.length) { mismatches.push('lines'); continue; }
      finalLines.forEach((line, i) => Object.keys(line).forEach(field => { if (supplied.lines[i]?.[field] !== line[field]) mismatches.push(`lines[${i}].${field}`); }));
    } else if (supplied[key] !== recalculated[key]) mismatches.push(key);
  }
  return { matches: mismatches.length === 0, mismatches, recalculated };
}

export async function verifyLocalSaleBatch(body, openingLotsByProduct = {}, authenticatedDeviceId, effectiveGstRates = null) {
  if (!body || !Array.isArray(body.entries) || body.entries.length > 100) throw new TypeError('entries must contain at most 100 sales');
  if (typeof body.batch_id !== 'string' || !body.batch_id.trim() || body.batch_id.length > 128) throw new TypeError('invalid batch id');
  const cutoff = body.cutoff_at;
  const validCutoff = /^\d{4}-\d{2}-\d{2}T(16:00:00|00:00:00)\+05:30$/.test(cutoff ?? '');
  if (!validCutoff || !isIsoDate(body.business_date) || !isIsoDate(cutoff.slice(0, 10))) throw new TypeError('valid 16:00 or midnight IST cutoff and business date are required');
  const cutoffDate = cutoff.slice(0, 10);
  const midnightDate = new Date(Date.parse(`${cutoffDate}T00:00:00+05:30`) - 1).toISOString().slice(0, 10);
  if (cutoff.includes('T16:00:00') && cutoffDate !== body.business_date || cutoff.includes('T00:00:00') && midnightDate !== body.business_date) throw new TypeError('cutoff does not belong to business date');
  await validateSequenceManifest(body, authenticatedDeviceId);
  const refs = new Set();
  const cutoffMillis = Date.parse(cutoff);
  let previousSequence = 0;
  const results = body.entries.map(entry => {
    if (!entry || typeof entry.client_ref !== 'string' || !entry.client_ref.trim() || refs.has(entry.client_ref)) throw new TypeError('client references must be unique');
    refs.add(entry.client_ref);
    if (entry.business_date !== body.business_date) throw new TypeError('all sales must use the batch business date');
    if (!Number.isSafeInteger(entry.created_at_millis) || entry.created_at_millis > cutoffMillis || new Date(entry.created_at_millis + 330 * 60_000).toISOString().slice(0, 10) !== body.business_date) throw new TypeError('sales must be before the IST cutoff and use its business date');
    if (!Number.isSafeInteger(entry.device_sequence) || entry.device_sequence <= previousSequence) throw new TypeError('sale sequence must be strictly increasing');
    previousSequence = entry.device_sequence;
    const source = parseSnapshot(entry.source_json, 'source snapshot');
    if (Array.isArray(source.payments)) {
      const modes = source.payments.map(payment => payment?.payment_mode);
      if (new Set(modes).size !== modes.length) throw new TypeError('duplicate payment modes are ambiguous');
    }
    const result = replayLocalSaleCalculation(entry.source_json, entry.calculation_json);
    if (effectiveGstRates) {
      source.items.forEach((item, index) => {
        const authoritative = effectiveGstRates.get(item.id);
        if (!authoritative || authoritative.effective_from > body.business_date) {
          throw new TypeError("item " + item.id + " has no GST rate effective on " + body.business_date);
        }
        if (item.gst_rate_bps !== authoritative.gst_rate_bps) result.mismatches.push("items[" + index + "].gst_rate_bps");
      });
    }
    if (!Array.isArray(entry.fifo_allocations) || !Array.isArray(entry.voucher_lines)) throw new TypeError('FIFO and journal snapshots are required');
    const mismatches = [...result.mismatches];
    const calculated = result.recalculated;
    const allocated = new Map();
    let cogs = 0;
    for (const allocation of entry.fifo_allocations) {
      if (!Number.isSafeInteger(allocation?.line_number) || allocation.line_number < 0 || !Number.isSafeInteger(allocation?.allocation_number) || allocation.allocation_number < 0 || !Number.isSafeInteger(allocation?.qty_milli) || allocation.qty_milli < 1 || !Number.isSafeInteger(allocation?.cost_paise) || allocation.cost_paise < 0 || !Number.isSafeInteger(allocation?.lot_id)) throw new TypeError('FIFO allocation is invalid');
      const key = `${allocation.line_number}:${allocation.allocation_number}`;
      if (allocated.has(key)) throw new TypeError('duplicate FIFO allocation number');
      allocated.set(key, allocation);
    }
    const serverAllocations = [];
    calculated.lines.forEach((line, index) => {
      const item = openingLotsByProduct[line.product_id];
      if (!item || item.kind !== line.kind) throw new TypeError(`item ${line.product_id} is not available in this company`);
      if (line.kind === 'service') return;
      let plan;
      try { plan = planConsumeLots({ id: line.product_id, kind: item.kind }, item.lots, line.quantity_milli); }
      catch (error) { if (error instanceof InsufficientStock) throw new TypeError(`insufficient opening stock for line ${index}`); throw error; }
      openingLotsByProduct[line.product_id].lots = plan.remainingLots;
      cogs += plan.cogsPaise;
      if (!Number.isSafeInteger(cogs)) throw new TypeError('FIFO cost exceeds safe integer range');
      plan.allocations.forEach((allocation, allocationNumber) => serverAllocations.push({ line_number: index, allocation_number: allocationNumber, lot_id: allocation.lotId, qty_milli: allocation.qty_milli, cost_paise: allocation.costPaise }));
    });
    if (allocated.size !== serverAllocations.length) throw new TypeError('FIFO allocation count does not match Worker replay');
    serverAllocations.forEach((expected, index) => {
      const actual = allocated.get(`${expected.line_number}:${expected.allocation_number}`);
      if (!actual || actual.lot_id !== expected.lot_id || actual.qty_milli !== expected.qty_milli || actual.cost_paise !== expected.cost_paise) throw new TypeError(`FIFO allocation does not match Worker replay at ${index}`);
    });
    let expectedVoucher;
    try {
      expectedVoucher = saleVoucherLines({
        total: calculated.total_paise, goodsTaxable: calculated.goods_taxable_paise, serviceTaxable: calculated.service_taxable_paise,
        cgst: calculated.cgst_paise, sgst: calculated.sgst_paise, igst: calculated.igst_paise, roundOff: calculated.round_off_paise,
        cogs, paymentMode: source.payment_mode,
        settlements: source.payments?.map(payment => ({ paymentMode: payment.payment_mode, amountPaise: payment.amount_paise })),
      });
    } catch { throw new TypeError('sale settlement or journal inputs are invalid'); }
    if (entry.voucher_lines.length !== expectedVoucher.lines.length) mismatches.push('voucher_lines');
    expectedVoucher.lines.forEach((line, index) => {
      const normalized = { account_code: line.account, debit_paise: line.debit, credit_paise: line.credit };
      ['account_code', 'debit_paise', 'credit_paise'].forEach(field => {
        if (entry.voucher_lines[index]?.[field] !== normalized[field]) mismatches.push(`voucher_lines[${index}].${field}`);
      });
    });
    return { client_ref: entry.client_ref, matches: mismatches.length === 0, mismatches };
  });
  return { batch_id: body.batch_id, business_date: body.business_date, verified_count: results.length, matches: results.every(result => result.matches), results };
}

async function sha256(text) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('');
}

// The manifest identifies the sequence. Persist a fingerprint of the entire
// ordered sale evidence so a retry cannot silently replace an invoice.
export function digestLocalSaleEntries(entries) {
  return sha256(JSON.stringify(entries));
}

async function validateSequenceManifest(body, authenticatedDeviceId) {
  const manifest = body?.manifest;
  const entries = body?.entries;
  if (!manifest || typeof manifest !== 'object' || Array.isArray(manifest)) throw new TypeError('signed completeness manifest is required');
  if (typeof authenticatedDeviceId !== 'string' || !/^[0-9a-f]{64}$/.test(authenticatedDeviceId) ||
      body.device_id !== authenticatedDeviceId || manifest.device_id !== authenticatedDeviceId) throw new TypeError('manifest device does not match the authenticated writer');
  if (manifest.business_date !== body.business_date || manifest.cutoff_at !== body.cutoff_at) throw new TypeError('manifest date or cutoff does not match the batch');
  if (!Number.isSafeInteger(manifest.count) || manifest.count !== entries.length) throw new TypeError('manifest count does not match sale entries');
  if (manifest.count === 0) {
    if (manifest.first_sequence !== null || manifest.last_sequence !== null) throw new TypeError('empty manifest cannot claim a sequence range');
  } else if (!Number.isSafeInteger(manifest.first_sequence) || manifest.first_sequence < 1 ||
      !Number.isSafeInteger(manifest.last_sequence) || manifest.last_sequence < manifest.first_sequence ||
      manifest.last_sequence - manifest.first_sequence + 1 !== manifest.count) throw new TypeError('manifest sequence range is incomplete');
  if (typeof manifest.ordered_digest !== 'string' || !/^[0-9a-f]{64}$/.test(manifest.ordered_digest)) throw new TypeError('manifest digest is invalid');
  const canonical = entries.map((entry, index) => {
    const expected = manifest.count === 0 ? null : manifest.first_sequence + index;
    if (expected === null) throw new TypeError('empty manifest cannot contain sale entries');
    if (!Number.isSafeInteger(expected) || entry?.device_sequence !== expected) throw new TypeError('sale sequence contains a gap or is out of order');
    if (typeof entry.client_ref !== 'string' || entry.client_ref.length > 128 || /[\t\r\n]/.test(entry.client_ref)) throw new TypeError('sale reference cannot be included in the manifest');
    return { device_sequence: expected, client_ref: entry.client_ref };
  });
  const digest = await sha256(canonical.map(entry => `${entry.device_sequence}\t${entry.client_ref}\n`).join(''));
  if (digest !== manifest.ordered_digest) throw new TypeError('manifest digest does not match ordered sale entries');
}
