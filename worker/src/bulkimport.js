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
import { parseQuantityMilli, quantityFromMilli, paiseForQuantity, InvalidQuantity } from './quantity.js';

function normalizeHeaderKey(value) {
  return String(value ?? '').normalize('NFKC').replace(/^\uFEFF/, '')
    .toLowerCase().replace(/[^a-z0-9]/g, '');
}

const IMPORT_HEADER_KEYS = new Set([
  'name', 'name*', 'partyname', 'nameofparty', 'ledgername', 'customername', 'suppliername',
  'itemname', 'productname', 'nameofitem', 'stockitemname', 'itemdescription',
  'uniqueid', 'productid', 'hisabproductid', 'itemid', 'itemcode', 'code',
  'saleprice', 'purchaseprice', 'itemstockqty', 'itemstockquantity', 'stockquantity',
  'openingstockquantity', 'actualqty', 'quantity',
  'itemstockvalue', 'openingbalance', 'drcr', 'contactno', 'contactnumber', 'email', 'emailid',
  'category', 'itemcategory', 'costpaise', 'totalcostpaise',
]);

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

  // Some customer workbooks place a title or company heading above the actual
  // column row. Pick the first strong header candidate near the top instead
  // of treating that title as a single-column header and rejecting every row.
  let headerIndex = 0;
  for (let idx = 0; idx < Math.min(nonEmpty.length, 20); idx += 1) {
    const score = nonEmpty[idx].reduce((count, value) =>
      count + (IMPORT_HEADER_KEYS.has(normalizeHeaderKey(value)) ? 1 : 0), 0);
    if (score >= 2) { headerIndex = idx; break; }
  }

  const headerCounts = new Map();
  const header = nonEmpty[headerIndex].map(raw => {
    const name = raw.trim();
    const count = (headerCounts.get(name) ?? 0) + 1;
    headerCounts.set(name, count);
    return count === 1 ? name : `${name}__${count}`;
  });
  const rows = [];
  for (let r = headerIndex + 1; r < nonEmpty.length; r += 1) {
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

function cell(row, ...names) {
  for (const name of names) {
    const value = row[name];
    if (value !== undefined && String(value).trim() !== '') return String(value).trim();
  }
  // Imported workbook headers vary between sheets (for example `Item Name`,
  // `item name`, `Item Name *`, and `Name of Item`). Match labels by their
  // meaningful characters so capitalization, BOMs, punctuation, and spacing
  // do not turn valid rows into misleading "name is required" errors.
  const aliases = new Set(names.map(normalizeHeaderKey));
  for (const [header, value] of Object.entries(row)) {
    if (aliases.has(normalizeHeaderKey(header)) && value !== undefined && String(value).trim() !== '') {
      return String(value).trim();
    }
  }
  return '';
}

/** Parse a rupee value to integer paise without floating point. */
function rupeesToPaise(value) {
  if (value === undefined || value === null || String(value).trim() === '') return undefined;
  const text = String(value).trim().replace(/[₹,\s]/g, '');
  const match = /^(\d+)(?:\.(\d{1,2}))?$/.exec(text);
  if (!match) return NaN;
  const fraction = (match[2] ?? '').padEnd(2, '0');
  const paise = Number(match[1]) * 100 + Number(fraction || 0);
  return Number.isSafeInteger(paise) ? paise : NaN;
}

/** Percent cells become basis points (5% => 500) using integer arithmetic. */
function percentToBps(value) {
  if (value === undefined || value === null || String(value).trim() === '') return undefined;
  const text = String(value).trim()
    .replace(/^(?:(?:IGST|CGST|SGST|GST)(?:\s*\+\s*(?:CGST|SGST))?)(?:\s*[@:]\s*|\s+)/i, '')
    .replace(/%/g, '').replace(/\s/g, '');
  const match = /^(\d+)(?:\.(\d{1,2}))?$/.exec(text);
  if (!match) return NaN;
  const hundredths = Number(match[1]) * 100 + Number((match[2] ?? '').padEnd(2, '0') || 0);
  return Number.isSafeInteger(hundredths) ? hundredths : NaN;
}

function sampleId(rawCode, name, line) {
  const source = rawCode || name;
  const slug = String(source).toLowerCase().replace(/[^a-z0-9_-]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 63);
  return slug || `item-${line}`;
}

function dateCell(value) {
  if (!value) return undefined;
  const text = String(value).trim();
  if (/^\d{4}-\d{2}-\d{2}$/.test(text)) return text;
  if (/^\d+(?:\.0+)?$/.test(text)) {
    const serial = Number(text);
    if (Number.isSafeInteger(serial) && serial >= 1 && serial <= 2_958_465) {
      const date = new Date(Date.UTC(1899, 11, 30) + serial * 86_400_000);
      return date.toISOString().slice(0, 10);
    }
  }
  const dmy = /^(\d{1,2})[/-](\d{1,2})[/-](\d{4})$/.exec(text);
  if (!dmy) return text;
  return `${dmy[3]}-${dmy[2].padStart(2, '0')}-${dmy[1].padStart(2, '0')}`;
}

/**
 * Build a party-import plan: validated inputs + per-line errors. Reuses
 * validateParty while generating an omitted code and defaulting an omitted
 * party type to customer for spreadsheet setup.
 * Line numbers are 1-based over the DATA rows (header excluded).
 */
export function planPartyImport(rows, { openingBalanceDir } = {}) {
  const valid = [];
  const errors = [];
  rows.forEach((row, idx) => {
    const line = idx + 1;
    const name = cell(row, 'name', 'Name*', 'Name', 'Party Name', 'Name of Party', 'Ledger Name', 'Customer Name', 'Supplier Name');
    const rawCode = cell(row, 'code', 'Code');
    const balanceSide = cell(row, 'Dr/Cr', 'DR/CR', 'Dr Cr', 'Balance Type').toUpperCase();
    if (balanceSide && !['DR', 'CR'].includes(balanceSide)) {
      errors.push({ line, error: 'Dr/Cr must be DR (sundry debtor) or CR (sundry creditor)' });
      return;
    }
    const declaredType = cell(row, 'party_type', 'Party Type').toLowerCase();
    const sideType = balanceSide === 'DR' ? 'customer' : balanceSide === 'CR' ? 'supplier' : '';
    if (sideType && declaredType && sideType !== declaredType) {
      errors.push({ line, error: `Dr/Cr ${balanceSide} conflicts with Party Type ${declaredType}` });
      return;
    }
    const input = {
      code: rawCode || `P-${crypto.randomUUID()}`,
      name,
      party_type: declaredType || sideType || 'customer',
    };
    const phone = cell(row, 'phone', 'Contact No.', 'Contact Number');
    const email = cell(row, 'email', 'Email ID', 'Email');
    const address = cell(row, 'billing_address', 'Address');
    const shippingAddress = cell(row, 'shipping_address', 'Shipping Address');
    if (phone) input.phone = phone;
    if (email) input.email = email;
    if (address) input.billing_address = address;
    if (shippingAddress) input.shipping_address = shippingAddress;
    for (const f of ['gstin', 'phone', 'email', 'billing_address', 'state_code']) {
      if (row[f] !== undefined && row[f] !== '') input[f] = row[f];
    }
    const creditLimit = intCell(row.credit_limit_paise);
    if (creditLimit !== undefined) input.credit_limit_paise = creditLimit;
    const creditDays = intCell(row.credit_days);
    if (creditDays !== undefined) input.credit_days = creditDays;

    const rawOpening = cell(row, 'opening_balance_paise', 'Opening Balance');
    const ob = row.opening_balance_paise !== undefined
      ? intCell(row.opening_balance_paise)
      : rupeesToPaise(rawOpening);
    const dir = balanceSide.toLowerCase() ||
      cell(row, 'opening_balance_dir', 'Opening Balance Direction') || openingBalanceDir;
    if (ob !== undefined && ob !== 0) {
      input.opening_balance_paise = ob;
      input.opening_balance_dir = dir || undefined;
      const date = cell(row, 'opening_balance_as_on', 'Opening Date (dd/MM/yyyy)', 'Opening Date',
        'Opening Date (dd/MM/yyyy)__2', 'Opening Date (dd/MM/yyyy)__3');
      if (date) input.opening_balance_as_on = dateCell(date);
    } else {
      input.opening_balance_paise = 0;
      input.opening_balance_dir = 'none';
    }

    try {
      const party = validateParty(input);
      Object.defineProperty(party, '_import', {
        enumerable: false,
        value: {
          line,
          supplied: {
            code: Boolean(rawCode),
            party_type: Boolean(balanceSide || declaredType),
            gstin: Boolean(cell(row, 'gstin')),
            phone: Boolean(phone),
            email: Boolean(email),
            billing_address: Boolean(address),
            shipping_address: Boolean(shippingAddress),
            state_code: Boolean(cell(row, 'state_code')),
            credit_limit_paise: row.credit_limit_paise !== undefined && row.credit_limit_paise !== '',
            credit_days: row.credit_days !== undefined && row.credit_days !== '',
          },
          openingBalanceSupplied: rawOpening !== '',
        },
      });
      valid.push(party);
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
    let qtyMilli;
    try { qtyMilli = parseQuantityMilli(row.qty, { allowZero: false, maxMilli: 100_000_000 }); }
    catch { errors.push({ line, error: 'qty must be positive with at most 3 decimal places' }); return; }
    const cost = intCell(row.cost_paise);
    if (!productId) { errors.push({ line, error: 'product_id is required' }); return; }
    if (!Number.isInteger(cost) || cost < 0) { errors.push({ line, error: 'cost_paise must be a non-negative integer' }); return; }
    valid.push({ product_id: productId, qty: quantityFromMilli(qtyMilli), qty_milli: qtyMilli, cost_paise: cost });
  });
  return { valid, errors };
}

/**
 * Normalise the supplied item workbook (or a focused stock ledger) into
 * physical-count rows. Product ID or Item Code is preferred; when both are
 * blank the route resolves an existing item by its name. Purchase price is an
 * explicit per-unit cost fallback for an increase without total paise cost.
 */
export function planStockReconciliation(rows) {
  const valid = [];
  const errors = [];
  rows.forEach((row, idx) => {
    const line = idx + 1;
    const directId = cell(row, 'product_id', 'Product ID', 'Hisab Product ID', 'item_id', 'Item ID', 'id');
    const itemCode = cell(row, 'item_code', 'Item Code', 'Item Code*', 'Code');
    const name = cell(row, 'Item Name', 'name', 'Name');
    const productId = directId || (itemCode ? sampleId(itemCode, name, line) : '');
    const quantityText = cell(row, 'actual_qty', 'Actual Quantity', 'Opening Stock Quantity', 'Closing Quantity', 'Quantity');
    let actualQtyMilli;
    try { actualQtyMilli = parseQuantityMilli(quantityText, { maxMilli: 100_000_000 }); }
    catch { actualQtyMilli = NaN; }
    const totalCostCell = cell(row, 'cost_paise', 'total_cost_paise', 'Additional Stock Cost Paise');
    const totalCostPaise = intCell(totalCostCell);
    const purchasePriceCell = row.purchase_price_paise !== undefined
      ? row.purchase_price_paise
      : cell(row, 'Purchase Price');
    const unitCostPaise = row.purchase_price_paise !== undefined
      ? intCell(purchasePriceCell)
      : rupeesToPaise(purchasePriceCell);

    if (!productId && !itemCode && !name) {
      errors.push({ line, error: 'Product ID, Item Code or Item Name is required' }); return;
    }
    if (quantityText === '') { errors.push({ line, product_id: productId, error: 'actual_qty or Opening Stock Quantity is required' }); return; }
    if (!Number.isSafeInteger(actualQtyMilli)) {
      errors.push({ line, product_id: productId, error: 'actual quantity must be non-negative with at most 3 decimal places' }); return;
    }
    if (totalCostCell !== '' && (!Number.isSafeInteger(totalCostPaise) || totalCostPaise < 0)) {
      errors.push({ line, product_id: productId, error: 'cost_paise must be a non-negative whole number of paise' }); return;
    }
    if (purchasePriceCell !== '' && (!Number.isSafeInteger(unitCostPaise) || unitCostPaise < 0)) {
      errors.push({ line, product_id: productId, error: 'Purchase Price must be a non-negative amount with at most 2 decimal places' }); return;
    }
    valid.push({
      line,
      product_id: productId,
      product_code: itemCode || undefined,
      actual_qty: quantityFromMilli(actualQtyMilli),
      actual_qty_milli: actualQtyMilli,
      cost_paise: totalCostCell === '' ? undefined : totalCostPaise,
      unit_cost_paise: purchasePriceCell === '' ? undefined : unitCostPaise,
      txn_date: cell(row, 'txn_date', 'Count Date'),
      name,
    });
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
  const warnings = [];
  rows.forEach((row, idx) => {
    const line = idx + 1;
    const name = cell(row, 'name', 'Item Name', 'Item Name*', 'Product Name', 'Name of Item', 'Stock Item Name', 'Item Description');
    const sourceCode = cell(row, 'code', 'Item Code', 'Item Code*');
    const rawTaxCode = cell(row, 'tax_code', 'HSN');
    const taxCode = /^[A-Za-z][A-Za-z0-9_-]*$/.test(rawTaxCode) ? '' : rawTaxCode;
    if (rawTaxCode && !taxCode) {
      warnings.push({
        line,
        id: sampleId(sourceCode, name, line),
        warning: 'non-numeric HSN/SAC placeholder was left blank; enter a valid 4, 6 or 8 digit code before GST reporting',
      });
    }
    const input = {
      // IDs are owned by Hisab. Never trust a spreadsheet ID or derive a
      // database ID from a user-facing item code; existing items are resolved
      // by code/name in the route and retain their persisted ID.
      id: `item-${crypto.randomUUID()}`,
      name,
      kind: row.kind || undefined,
      price: row.price_paise !== undefined ? intCell(row.price_paise) : rupeesToPaise(cell(row, 'Sale Price')),
      gst_rate_bps: row.gst_rate_bps !== undefined ? intCell(row.gst_rate_bps) : percentToBps(cell(row, 'Tax Rate')),
      unit: row.unit || undefined,
      tax_code: taxCode,
      code: /^\d{1,6}$/.test(sourceCode) ? sourceCode : (row.code || undefined),
      barcode: row.barcode || undefined,
      price_mode: row.price_mode || (cell(row, 'Tax Inclusive').toLowerCase() === 'yes' ? 'inclusive' :
        (cell(row, 'Tax Inclusive') ? 'exclusive' : undefined)),
      category: cell(row, 'category', 'Item Category') || undefined,
    };
    try {
      // Spreadsheet imports may omit HSN/SAC metadata; single-item creation
      // retains the stricter registered-business validation.
      const item = validateItem(input, { registration, allowMissingTaxCode: true });
      // Discount semantics are intentionally unspecified by this template.
      // Persist the values verbatim and never include them in tax or sale math.
      const discountType = cell(row, 'discount_type', 'Discount Type') || null;
      const saleDiscount = cell(row, 'sale_discount', 'Sale Discount') || null;
      if (discountType && discountType.length > 40) throw new InvalidItem('discount type must be at most 40 chars');
      if (saleDiscount && saleDiscount.length > 32) throw new InvalidItem('sale discount must be at most 32 chars');
      const purchasePrice = row.purchase_price_paise !== undefined
        ? intCell(row.purchase_price_paise)
        : rupeesToPaise(cell(row, 'Purchase Price'));
      if (purchasePrice === undefined) throw new InvalidItem('purchase price is required');
      if (!Number.isInteger(purchasePrice) || purchasePrice < 0) {
        throw new InvalidItem('purchase price must be a non-negative amount with at most 2 decimals');
      }
      const stockQtyText = cell(
        row, 'opening_stock_qty', 'Opening Stock Quantity', 'Item Stock Qty',
        'Item Stock quantity', 'Stock Quantity', 'Stock Quantity*',
      );
      if (stockQtyText === '') throw new InvalidItem('Item Stock Qty is required');
      let openingQtyMilli;
      try { openingQtyMilli = parseQuantityMilli(stockQtyText, { maxMilli: 100_000_000 }); }
      catch (err) {
        if (err instanceof InvalidQuantity) throw new InvalidItem('opening stock quantity must be non-negative with at most 3 decimal places');
        throw err;
      }
      const openingQty = quantityFromMilli(openingQtyMilli);
      if (openingQtyMilli > 0 && (!Number.isInteger(purchasePrice) || purchasePrice <= 0)) {
        throw new InvalidItem('purchase price is required when opening stock quantity is greater than zero');
      }
      const minQtyCell = cell(row, 'minimum_stock_qty', 'Minimum Stock Quantity');
      const minimumStockQty = minQtyCell ? intCell(minQtyCell) : undefined;
      if (minimumStockQty !== undefined && (!Number.isInteger(minimumStockQty) || minimumStockQty < 0)) {
        throw new InvalidItem('minimum stock quantity must be a non-negative whole number');
      }
      const stockValueCell = cell(row, 'opening_stock_cost_paise', 'Item Stock Value');
      const stockValue = row.opening_stock_cost_paise !== undefined
        ? intCell(row.opening_stock_cost_paise)
        : rupeesToPaise(stockValueCell);
      if (stockValue !== undefined && (!Number.isSafeInteger(stockValue) || stockValue < 0)) {
        throw new InvalidItem('item stock value must be a non-negative amount with at most 2 decimals');
      }
      if (openingQty === 0 && stockValue !== undefined && stockValue !== 0) {
        warnings.push({
          line, id: item.id,
          warning: 'Item Stock Value was ignored because Item Stock Qty is 0; no inventory value was posted',
        });
      }
      const openingCost = openingQtyMilli === 0 ? 0 : (stockValue ?? paiseForQuantity(purchasePrice ?? 0, openingQtyMilli));
      if (!Number.isSafeInteger(openingCost)) throw new InvalidItem('opening stock value is too large');
      if (openingQty > 0 && openingCost <= 0) {
        throw new InvalidItem('item stock value must be positive when item stock quantity is greater than zero');
      }
      valid.push({
        line, item, billing_basis: row.billing_basis || undefined,
        purchase_price_paise: purchasePrice ?? null,
        discount_type: discountType,
        sale_discount: saleDiscount,
        opening_stock_qty: openingQty,
        opening_stock_qty_milli: openingQtyMilli,
        stock_qty_supplied: stockQtyText !== '',
        opening_stock_cost_paise: openingCost,
        stock_value_paise: stockValue,
        minimum_stock_qty: minimumStockQty ?? null,
        item_location: cell(row, 'item_location', 'Item Location') || null,
      });
    } catch (err) {
      if (err instanceof InvalidItem) errors.push({ line, id: row.id || '', error: err.message });
      else throw err;
    }
  });
  return { valid, errors, warnings };
}
