/**
 * Bulk CSV import: a dependency-free CSV parser and row planners for party and
 * stock imports. Pure — no database, no posting.
 *
 * CSV, not XLSX, deliberately: parsing a real .xlsx is a binary ZIP + XML
 * format that needs a library (a new dependency, which needs separate
 * approval). CSV is the common bulk format every spreadsheet exports, and it
 * can be parsed correctly here with no dependency. An XLSX adapter can convert
 * to the same row shape later without changing the planners or routes.
 *
 * The planners reuse the SAME validators the single-create routes use
 * (validateParty, and the item/stock rules), so a bulk row cannot bypass a
 * check that a single create enforces. Each bad row is collected with its line
 * number instead of aborting the whole file.
 */

import { validateParty, Invalid as InvalidParty } from './parties.js';
import { validateItem, Invalid as InvalidItem } from './items.js';

/**
 * Parse CSV text into an array of header-keyed row objects.
 *
 * Handles quoted fields (which may contain commas, newlines and escaped `""`
 * quotes) and CRLF. The first non-empty record is the header. A short row is
 * padded so every header key is present; extra columns are ignored.
 */
export function parseCsv(text) {
  if (typeof text !== 'string') throw new TypeError('csv must be a string');

  const records = [];
  let field = '';
  let record = [];
  let inQuotes = false;
  let i = 0;
  const n = text.length;
  let started = false; // whether the current record has any content

  const pushField = () => { record.push(field); field = ''; };
  const pushRecord = () => { records.push(record); record = []; started = false; };

  while (i < n) {
    const c = text[i];
    if (inQuotes) {
      if (c === '"') {
        if (text[i + 1] === '"') { field += '"'; i += 2; continue; }
        inQuotes = false; i += 1; continue;
      }
      field += c; i += 1; continue;
    }
    if (c === '"') { inQuotes = true; started = true; i += 1; continue; }
    if (c === ',') { pushField(); started = true; i += 1; continue; }
    if (c === '\r') { i += 1; continue; }
    if (c === '\n') {
      if (started || field !== '' || record.length) { pushField(); pushRecord(); }
      i += 1; continue;
    }
    field += c; started = true; i += 1;
  }
  // flush trailing field/record (no final newline)
  if (started || field !== '' || record.length) { pushField(); pushRecord(); }

  // Drop fully-empty records (e.g. blank trailing lines).
  const nonEmpty = records.filter(r => r.some(v => v.trim() !== '') || r.length > 1);
  if (nonEmpty.length === 0) return [];

  const header = nonEmpty[0].map(h => h.trim());
  const rows = [];
  for (let r = 1; r < nonEmpty.length; r += 1) {
    const cols = nonEmpty[r];
    // skip a blank data line
    if (cols.length === 1 && cols[0].trim() === '') continue;
    const obj = {};
    header.forEach((key, idx) => { obj[key] = (cols[idx] ?? '').trim(); });
    rows.push(obj);
  }
  return rows;
}

/** Parse an integer from a CSV cell; '' => undefined (field absent). */
function intCell(v) {
  if (v === undefined || v === null || String(v).trim() === '') return undefined;
  const s = String(v).trim();
  if (!/^-?\d+$/.test(s)) return NaN; // signal a non-integer so the validator rejects it
  return Number(s);
}

/**
 * Build a party-import plan: validated inputs + per-line errors. Reuses
 * validateParty so a bulk row is held to the same rules as a single create.
 * Line numbers are 1-based over the DATA rows (header excluded).
 */
export function planPartyImport(rows) {
  const valid = [];
  const errors = [];
  rows.forEach((row, idx) => {
    const line = idx + 1;
    const input = {
      code: row.code,
      name: row.name,
      party_type: row.party_type,
    };
    for (const f of ['gstin', 'phone', 'email', 'billing_address', 'state_code']) {
      if (row[f] !== undefined && row[f] !== '') input[f] = row[f];
    }
    const creditLimit = intCell(row.credit_limit_paise);
    if (creditLimit !== undefined) input.credit_limit_paise = creditLimit;
    const creditDays = intCell(row.credit_days);
    if (creditDays !== undefined) input.credit_days = creditDays;

    const ob = intCell(row.opening_balance_paise);
    const dir = row.opening_balance_dir;
    if ((dir && dir !== 'none') || (ob !== undefined && ob !== 0)) {
      input.opening_balance_paise = ob;
      input.opening_balance_dir = dir || undefined;
      if (row.opening_balance_as_on) input.opening_balance_as_on = row.opening_balance_as_on;
    }

    try {
      valid.push(validateParty(input));
    } catch (err) {
      if (err instanceof InvalidParty) errors.push({ line, error: err.message });
      else throw err;
    }
  });
  return { valid, errors };
}

/**
 * Build a stock-import plan. Each row needs a product_id, a positive integer
 * qty and a non-negative integer cost_paise (total for the row). Existence of
 * the product and that it is a good is checked at the route (needs the DB); here
 * only the shape is validated.
 */
export function planStockImport(rows) {
  const valid = [];
  const errors = [];
  rows.forEach((row, idx) => {
    const line = idx + 1;
    const productId = (row.product_id ?? '').trim();
    const qty = intCell(row.qty);
    const cost = intCell(row.cost_paise);
    if (!productId) { errors.push({ line, error: 'product_id is required' }); return; }
    if (!Number.isInteger(qty) || qty <= 0) { errors.push({ line, error: 'qty must be a positive integer' }); return; }
    if (!Number.isInteger(cost) || cost < 0) { errors.push({ line, error: 'cost_paise must be a non-negative integer' }); return; }
    valid.push({ product_id: productId, qty, cost_paise: cost });
  });
  return { valid, errors };
}

/**
 * Build an item-import plan. Numeric fields are integer cells: prices are
 * paise and GST is basis points, so CSV import cannot introduce floating-point
 * money or an unrecognised tax rate. The route validates billing_basis because
 * that service rule is shared with the single-item route and needs no DB here.
 */
export function planItemImport(rows, { registration = 'regular' } = {}) {
  const valid = [];
  const errors = [];
  rows.forEach((row, idx) => {
    const line = idx + 1;
    const input = {
      id: row.id,
      name: row.name,
      kind: row.kind || undefined,
      price: intCell(row.price_paise),
      gst_rate_bps: intCell(row.gst_rate_bps),
      unit: row.unit || undefined,
      tax_code: row.tax_code,
      code: row.code || undefined,
      barcode: row.barcode || undefined,
      price_mode: row.price_mode || undefined,
      category: row.category || undefined,
    };
    try {
      const item = validateItem(input, { registration });
      valid.push({ line, item, billing_basis: row.billing_basis || undefined });
    } catch (err) {
      if (err instanceof InvalidItem) errors.push({ line, id: row.id || '', error: err.message });
      else throw err;
    }
  });
  return { valid, errors };
}
