/**
 * Party master validation: the Phase 6 party (customer/supplier) schema
 * (migration 0019). Pure functions — no database, no posting.
 *
 * A party is a named counterparty with a stable code, optional contact and
 * credit terms, and an optional opening balance. The opening balance is the
 * only part that touches money, and it is deliberately strict:
 *
 *   - it is an integer paise amount (never float — the same rule the whole
 *     system follows), and
 *   - it carries an explicit direction (dr | cr | none) rather than a signed
 *     number, so the posting side is unambiguous and a sign error cannot flip
 *     a receivable into a payable, and
 *   - 'none' must be a zero amount and dr/cr a positive amount, so the stored
 *     pair cannot describe a contradictory "none of 500".
 *
 * The opening balance is immutable once a party is created: it is posted to the
 * ledger exactly once, at creation, and a PATCH may not touch it (a correction
 * is a separate later voucher, not an edit of a posted entry — AGENTS.md 5.1).
 */

import { isIsoDate } from './services.js';

/** A party is one or the other in the beta. Closed set, matching the CHECK. */
export const PARTY_TYPES = ['customer', 'supplier'];

/** Opening-balance direction. 'none' means no opening entry. */
export const OPENING_DIRECTIONS = ['dr', 'cr', 'none'];

/** Party code shape — same family as the project code (human-facing, in URLs). */
const CODE_RE = /^[A-Za-z0-9][A-Za-z0-9_\-\/]{0,39}$/;

/**
 * GSTIN: 2-digit state code, 10-char PAN, entity digit, 'Z', checksum char.
 * Shape-checked only; this does not verify the checksum or call any registry.
 */
const GSTIN_RE = /^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z]{1}[1-9A-Z]{1}Z[0-9A-Z]{1}$/;

/** Paise ceiling for a single stored value: shared 10-lakh-rupee cap. */
const MAX_PAISE = 100_000_000_000; // ₹100 crore — opening balances can be large

class Invalid extends Error {}
const bad = msg => { throw new Invalid(msg); };

export { Invalid };

/**
 * Validate a party. Returns a normalised row; throws Invalid naming the field.
 * On a partial (PATCH) only the supplied fields are validated.
 *
 * Opening-balance fields are only accepted at creation (partial = false). A
 * PATCH that mentions any of them is rejected, because the balance has already
 * been posted and the ledger entry is immutable.
 */
export function validateParty(body, { partial = false } = {}) {
  if (body === null || typeof body !== 'object' || Array.isArray(body)) {
    bad('expected a party object');
  }
  const out = {};
  const has = k => body[k] !== undefined && body[k] !== null;

  if (!partial || has('code')) {
    if (typeof body.code !== 'string' || !CODE_RE.test(body.code)) {
      bad('code must be 1-40 chars of letters, digits, _ - or /');
    }
    out.code = body.code;
  }

  if (!partial || has('name')) {
    if (typeof body.name !== 'string' || !body.name.trim() || body.name.length > 200) {
      bad('name is required and must be at most 200 chars');
    }
    out.name = body.name.trim();
  }

  if (!partial || has('party_type')) {
    if (typeof body.party_type !== 'string' || !PARTY_TYPES.includes(body.party_type)) {
      bad(`party_type must be one of: ${PARTY_TYPES.join(', ')}`);
    }
    out.party_type = body.party_type;
  }

  if (has('gstin')) {
    const g = String(body.gstin).trim().toUpperCase();
    if (!g && partial) out.gstin = null;
    else {
      if (!GSTIN_RE.test(g)) bad('gstin must be a valid 15-character GSTIN');
      out.gstin = g;
    }
  } else if (!partial) {
    out.gstin = null;
  }

  for (const field of ['phone', 'email', 'billing_address', 'shipping_address', 'state_code']) {
    if (has(field)) {
      const v = String(body[field]).trim();
      if (v.length > 256) bad(`${field} must be at most 256 chars`);
      out[field] = v || null;
    } else if (!partial) {
      out[field] = null;
    }
  }

  if (has('credit_limit_paise')) {
    if (!Number.isInteger(body.credit_limit_paise) || body.credit_limit_paise < 0 ||
        body.credit_limit_paise > MAX_PAISE) {
      bad('credit_limit_paise must be a non-negative integer in paise');
    }
    out.credit_limit_paise = body.credit_limit_paise;
  } else if (!partial) {
    out.credit_limit_paise = null;
  }

  if (has('credit_days')) {
    if (!Number.isInteger(body.credit_days) || body.credit_days < 0 || body.credit_days > 100000) {
      bad('credit_days must be a non-negative whole number of days');
    }
    out.credit_days = body.credit_days;
  } else if (!partial) {
    out.credit_days = null;
  }

  // group_id: assign/clear a party's group. PATCH-only (assigned after create).
  // A positive integer references a party_groups row; null clears membership.
  if (body.group_id !== undefined) {
    if (!partial) bad('group_id is assigned via PATCH, not at creation');
    if (body.group_id === null) {
      out.group_id = null;
    } else if (Number.isInteger(body.group_id) && body.group_id > 0) {
      out.group_id = body.group_id;
    } else {
      bad('group_id must be a positive integer or null');
    }
  }

  // is_active: patchable (restore/hide), never set at creation.
  if (has('is_active')) {
    if (partial) {
      const v = body.is_active;
      if (v === 1 || v === true) out.is_active = 1;
      else if (v === 0 || v === false) out.is_active = 0;
      else bad('is_active must be a boolean');
    } else {
      bad('is_active cannot be set at creation');
    }
  }

  // --- opening balance ------------------------------------------------------
  // Opening-balance fields are creation-only. They post one immutable voucher;
  // a PATCH that mentions any of them is a mistake, not an edit.
  const mentionsOpening =
    has('opening_balance_paise') || has('opening_balance_dir') || has('opening_balance_as_on');
  if (partial) {
    if (mentionsOpening) {
      bad('opening balance is immutable once posted and cannot be patched');
    }
  } else {
    const dir = has('opening_balance_dir') ? body.opening_balance_dir : 'none';
    if (typeof dir !== 'string' || !OPENING_DIRECTIONS.includes(dir)) {
      bad(`opening_balance_dir must be one of: ${OPENING_DIRECTIONS.join(', ')}`);
    }
    const amount = has('opening_balance_paise') ? body.opening_balance_paise : 0;
    if (!Number.isInteger(amount) || amount < 0 || amount > MAX_PAISE) {
      bad('opening_balance_paise must be a non-negative integer in paise');
    }

    if (dir === 'none') {
      if (amount !== 0) bad('opening_balance_paise must be 0 when there is no opening balance');
      out.opening_balance_dir = 'none';
      out.opening_balance_paise = 0;
      out.opening_balance_as_on = null;
    } else {
      if (amount <= 0) bad('opening_balance_paise must be positive for a dr/cr opening balance');
      if (!has('opening_balance_as_on') || !isIsoDate(body.opening_balance_as_on)) {
        bad('opening_balance_as_on must be an ISO calendar date (YYYY-MM-DD) when an opening balance is set');
      }
      out.opening_balance_dir = dir;
      out.opening_balance_paise = amount;
      out.opening_balance_as_on = body.opening_balance_as_on;
    }
  }

  if (has('actor_id')) {
    const actor = String(body.actor_id).trim();
    if (actor.length > 128) bad('actor_id must be at most 128 chars');
    out.actor_id = actor || null;
  } else if (!partial) {
    out.actor_id = null;
  }

  if (has('business_date')) {
    if (!isIsoDate(body.business_date)) bad('business_date must be an ISO calendar date (YYYY-MM-DD)');
    out.business_date = body.business_date;
  } else if (!partial) {
    out.business_date = null;
  }

  if (!Object.keys(out).length) bad('no fields to update');
  return out;
}
