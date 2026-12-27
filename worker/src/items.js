/**
 * Item management. Admin only — an item's GST rate and HSN code decide what a
 * legal document says, so this is not something a token shipped inside an APK
 * may change.
 *
 * Validation here is deliberately strict. A wrong GST rate is not a typo that
 * shows up as a broken screen: it silently produces months of incorrect
 * invoices and an incorrect return, and by the time anyone notices, the money
 * has been collected from customers at the wrong rate.
 */

/**
 * The real GST slabs, in basis points.
 *
 * A closed set, not a range: 15% is not a GST rate, and accepting it would let
 * a typo become a filed return. 3% covers gold and silver, 0.25% rough
 * diamonds — rare but real, so they belong in the list rather than forcing a
 * later migration.
 */
export const GST_SLABS_BPS = [0, 25, 300, 500, 1200, 1800, 2800];

/**
 * Unit Quantity Codes as GST returns require them. Not exhaustive — the full
 * list runs to dozens — but these cover retail and services, and an unknown
 * code is rejected rather than silently filed.
 */
export const UNITS = [
  'PCS', 'KGS', 'GMS', 'LTR', 'MLT', 'MTR', 'BOX', 'PAC', 'BAG', 'DOZ',
  'BTL', 'TUB', 'SET', 'PRS', 'NOS',
  'NA',   // services: nothing is being counted
];

const KINDS = ['good', 'service'];

/** Item ids and codes appear in URLs and are typed at a counter. */
const ID_RE = /^[a-z0-9][a-z0-9_-]{0,62}$/;
const CODE_RE = /^\d{1,6}$/;
const BARCODE_RE = /^[A-Za-z0-9._-]{4,32}$/;

class Invalid extends Error {}
const bad = msg => { throw new Invalid(msg); };

/**
 * Validate a full item. Returns a normalised row; throws Invalid with a message
 * naming the field, so the admin screen can show something useful rather than
 * "400".
 *
 * @param registration so a regular dealer is held to the HSN/SAC requirement
 *        while an unregistered shop, which issues no tax invoice, is not
 */
export function validateItem(body, { registration = 'regular', partial = false, allowMissingTaxCode = false } = {}) {
  const out = {};
  const has = k => body[k] !== undefined && body[k] !== null;

  if (!partial || has('id')) {
    if (typeof body.id !== 'string' || !ID_RE.test(body.id)) {
      bad('id must be lowercase letters, digits, dash or underscore (max 63)');
    }
    out.id = body.id;
  }

  if (!partial || has('name')) {
    const name = typeof body.name === 'string' ? body.name.trim() : '';
    if (!name || name.length > 120) bad('name is required (max 120 chars)');
    out.name = name;
  }

  if (!partial || has('kind')) {
    const kind = body.kind ?? 'good';
    if (!KINDS.includes(kind)) bad(`kind must be one of: ${KINDS.join(', ')}`);
    out.kind = kind;
  }

  if (!partial || has('price')) {
    // Integer paise. A float price is the start of every rounding bug in a POS.
    if (!Number.isInteger(body.price) || body.price < 0 || body.price > 100_000_000) {
      bad('price must be a non-negative integer in paise (max 10 lakh rupees)');
    }
    out.price = body.price;
  }

  if (!partial || has('gst_rate_bps')) {
    const rate = body.gst_rate_bps ?? 0;
    if (!GST_SLABS_BPS.includes(rate)) {
      bad(`gst_rate_bps must be a real GST slab: ${GST_SLABS_BPS.join(', ')}`);
    }
    out.gst_rate_bps = rate;
  }

  if (!partial || has('unit')) {
    const kind = out.kind ?? body.kind ?? 'good';
    const unit = body.unit ?? (kind === 'service' ? 'NA' : 'PCS');
    if (!UNITS.includes(unit)) bad(`unit must be a valid UQC: ${UNITS.join(', ')}`);
    out.unit = unit;
  }

  if (!partial || has('primary_unit_label')) {
    const uqc = out.unit ?? body.unit ?? ((out.kind ?? body.kind) === 'service' ? 'NA' : 'PCS');
    const label = has('primary_unit_label') ? String(body.primary_unit_label).trim() : uqc;
    if (!label || label.length > 40) bad('primary_unit_label must contain 1 to 40 characters');
    out.primary_unit_label = label;
  }

  const secondaryFields = ['secondary_unit_label', 'secondary_unit_uqc', 'secondary_to_primary_milli'];
  if (!partial || secondaryFields.some(has)) {
    const label = typeof body.secondary_unit_label === 'string' ? body.secondary_unit_label.trim() : '';
    const secondaryUqc = typeof body.secondary_unit_uqc === 'string' ? body.secondary_unit_uqc.trim() : '';
    const factor = body.secondary_to_primary_milli ?? null;
    if (!label) {
      if (secondaryUqc || factor !== null) bad('secondary unit code and conversion must be empty when no secondary unit is set');
      out.secondary_unit_label = '';
      out.secondary_unit_uqc = '';
      out.secondary_to_primary_milli = null;
    } else {
      if (label.length > 40) bad('secondary_unit_label must be at most 40 characters');
      if (!UNITS.includes(secondaryUqc)) bad(`secondary_unit_uqc must be a valid UQC: ${UNITS.join(', ')}`);
      if (!Number.isSafeInteger(factor) || factor <= 0) {
        bad('a positive conversion factor in milli-primary units is required whenever a secondary unit is set');
      }
      out.secondary_unit_label = label;
      out.secondary_unit_uqc = secondaryUqc;
      out.secondary_to_primary_milli = factor;
    }
  }

  if (!partial || has('tax_code')) {
    const code = (body.tax_code ?? '').toString().trim();
    // 4, 6 or 8 digits — not "4 to 8". An HSN is 4, 6 or 8 digits and a SAC is
    // always 6, so a 5- or 7-digit value is a dropped or doubled keystroke, and
    // it would sit on filed invoices and in the GSTR-1 HSN summary where the
    // portal rejects it.
    if (code && !/^(\d{4}|\d{6}|\d{8})$/.test(code)) {
      bad('tax_code must be an HSN of 4, 6 or 8 digits, or a 6-digit SAC');
    }
    out.tax_code = code;
  }

  // Direct item creation and explicit tax_code updates still require HSN/SAC
  // for regular registration. Bulk import can opt into blank tax metadata so
  // users can complete optional catalog fields later; malformed non-empty
  // codes are rejected in either path.
  if (registration === 'regular' && !allowMissingTaxCode && (!partial || has('tax_code')) && !out.tax_code) {
    bad('tax_code (HSN for goods, SAC for services) is required for a GST-registered business');
  }

  if (has('code')) {
    const code = String(body.code).trim();
    if (!CODE_RE.test(code)) bad('code must be 1-6 digits');
    out.code = code;
  } else if (!partial) {
    out.code = null;
  }

  if (has('barcode')) {
    const bc = String(body.barcode).trim();
    if (!BARCODE_RE.test(bc)) bad('barcode must be 4-32 letters, digits, dot, dash or underscore');
    out.barcode = bc;
  } else if (!partial) {
    out.barcode = null;
  }

  if (has('price_mode')) {
    if (!['inclusive', 'exclusive'].includes(body.price_mode)) {
      bad('price_mode must be inclusive or exclusive');
    }
    out.price_mode = body.price_mode;
  } else if (!partial) {
    out.price_mode = null;   // follow the shop-wide setting
  }

  if (has('category')) {
    const c = String(body.category).trim();
    if (c.length > 40) bad('category must be at most 40 chars');
    out.category = c || 'general';
  } else if (!partial) {
    out.category = 'general';
  }

  if (has('purchase_price_paise')) {
    if (!Number.isInteger(body.purchase_price_paise) || body.purchase_price_paise < 0 || body.purchase_price_paise > 100_000_000) {
      bad('purchase_price_paise must be a non-negative integer in paise');
    }
    out.purchase_price_paise = body.purchase_price_paise;
  } else if (!partial) out.purchase_price_paise = null;

  for (const [field, max] of [['discount_type', 40], ['sale_discount', 32]]) {
    if (has(field)) {
      const value = String(body[field]).trim();
      if (value.length > max) bad(`${field} must be at most ${max} chars`);
      out[field] = value || null;
    } else if (!partial) out[field] = null;
  }

  if (has('minimum_stock_qty')) {
    if (!Number.isInteger(body.minimum_stock_qty) || body.minimum_stock_qty < 0 || body.minimum_stock_qty > 2_000_000_000) {
      bad('minimum_stock_qty must be a non-negative whole number');
    }
    out.minimum_stock_qty = body.minimum_stock_qty;
  } else if (!partial) out.minimum_stock_qty = null;

  if (has('item_location')) {
    const location = String(body.item_location).trim();
    if (location.length > 100) bad('item_location must be at most 100 chars');
    out.item_location = location || null;
  } else if (!partial) out.item_location = null;

  // Restoring a hidden item. Only on a patch: a new item is always active, and
  // creating one pre-hidden would be a way to make an item nobody can find.
  if (partial && has('is_active')) {
    const v = body.is_active;
    if (v !== 0 && v !== 1 && v !== true && v !== false) {
      bad('is_active must be 0 or 1');
    }
    out.is_active = (v === 1 || v === true) ? 1 : 0;
  }

  if (!Object.keys(out).length) bad('no fields to update');
  return out;
}

export { Invalid };

/**
 * A service cannot hold stock, so `code`/`barcode` aside, the one thing that
 * must never happen is a lot against it. Callers check this before creating
 * opening stock.
 */
export const isService = row => row?.kind === 'service';
