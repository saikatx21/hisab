/**
 * Service master support: billing basis, rate-card validation, and
 * date-effective rate resolution. Pure functions — no database, no posting.
 *
 * A service in this system is a `products` row with kind = 'service'. This
 * module does not create or own services; it validates the two Phase 3
 * additions (how a service is billed, and what it costs on a given date) and
 * resolves the applicable rate for a document.
 *
 * Why resolution is strict about dates: a service invoice dated in June must
 * bill at June's rate even if the rate was raised in August. Choosing "today's"
 * rate would silently misprice backdated and historical documents and put a
 * wrong taxable value onto a filed GST return. This mirrors the date-effective
 * rule GST rates already follow (AGENTS.md 5.1).
 */

import { divRound } from './gst.js';

/** How a service is billed. A closed set; an unknown value is a bug, not a tier. */
export const BILLING_BASES = ['fixed', 'hourly', 'milestone', 'retainer'];

/** What a rate is measured against. Closed set, matching the 0009 CHECK. */
export const RATE_UNITS = ['per_hour', 'per_project', 'per_period'];

/** Item ids appear in URLs and are typed at a counter — same shape as items.js. */
const ID_RE = /^[a-z0-9][a-z0-9_-]{0,62}$/;

class Invalid extends Error {}
const bad = msg => { throw new Invalid(msg); };

export { Invalid };

/**
 * An ISO calendar date, validated for real existence (not just shape).
 *
 * '2026-04-31' passes a regex but is not a date — April has 30 days — and would
 * sort lexicographically between real dates, silently corrupting a rate window.
 * So the parsed value is round-tripped back to a string and compared.
 */
const ISO_DATE_RE = /^\d{4}-\d{2}-\d{2}$/;
export function isIsoDate(v) {
  if (typeof v !== 'string' || !ISO_DATE_RE.test(v)) return false;
  const d = new Date(`${v}T00:00:00Z`);
  if (Number.isNaN(d.getTime())) return false;
  // Reject overflow like 2026-04-31 -> 2026-05-01.
  return d.toISOString().slice(0, 10) === v;
}

/**
 * Validate a billing basis. NULL/undefined is allowed and normalises to null:
 * goods and unclassified legacy service rows carry no basis. A present value
 * must be one of the closed set.
 */
export function validateBillingBasis(basis) {
  if (basis === null || basis === undefined) return null;
  if (typeof basis !== 'string' || !BILLING_BASES.includes(basis)) {
    bad(`billing_basis must be one of: ${BILLING_BASES.join(', ')}`);
  }
  return basis;
}

/**
 * Validate a rate card. Returns a normalised row; throws Invalid naming the
 * field so the admin screen can show something useful.
 *
 * Dates are the point of the whole table, so they are validated for real
 * existence and ordering, not just presence.
 */
export function validateRateCard(body, { partial = false } = {}) {
  if (body === null || typeof body !== 'object' || Array.isArray(body)) {
    bad('expected a rate card object');
  }
  const out = {};
  const has = k => body[k] !== undefined && body[k] !== null;

  if (!partial || has('product_id')) {
    if (typeof body.product_id !== 'string' || !ID_RE.test(body.product_id)) {
      bad('product_id must be a valid service item id');
    }
    out.product_id = body.product_id;
  }

  if (!partial || has('rate_paise')) {
    // Integer paise. A float rate is the start of every rounding bug. Zero is
    // allowed: a free or complimentary service is a real rate, not a missing one.
    if (!Number.isInteger(body.rate_paise) || body.rate_paise < 0 || body.rate_paise > 100_000_000) {
      bad('rate_paise must be a non-negative integer in paise (max 10 lakh rupees)');
    }
    out.rate_paise = body.rate_paise;
  }

  if (!partial || has('rate_unit')) {
    if (typeof body.rate_unit !== 'string' || !RATE_UNITS.includes(body.rate_unit)) {
      bad(`rate_unit must be one of: ${RATE_UNITS.join(', ')}`);
    }
    out.rate_unit = body.rate_unit;
  }

  if (!partial || has('effective_from')) {
    if (!isIsoDate(body.effective_from)) {
      bad('effective_from must be an ISO calendar date (YYYY-MM-DD)');
    }
    out.effective_from = body.effective_from;
  }

  // effective_to is optional even on a full create: null = open-ended.
  if (has('effective_to')) {
    if (!isIsoDate(body.effective_to)) {
      bad('effective_to must be an ISO calendar date (YYYY-MM-DD)');
    }
    // A window cannot end before it starts. Only checkable when both are known.
    const from = out.effective_from ?? body.effective_from;
    if (isIsoDate(from) && body.effective_to < from) {
      bad('effective_to cannot be before effective_from');
    }
    out.effective_to = body.effective_to;
  } else if (!partial) {
    out.effective_to = null;
  }

  // A named tier overrides the default; blank/whitespace is the default (null).
  if (has('client_tier')) {
    const tier = String(body.client_tier).trim();
    if (tier.length > 40) bad('client_tier must be at most 40 chars');
    out.client_tier = tier || null;
  } else if (!partial) {
    out.client_tier = null;
  }

  if (!Object.keys(out).length) bad('no fields to update');
  return out;
}

/**
 * Resolve the rate applicable to a document.
 *
 * @param cards  rows shaped like service_rate_cards (as read from D1 or a test
 *               fixture). Only product_id, client_tier, rate_paise, rate_unit,
 *               effective_from, effective_to and is_active are read.
 * @param {{product_id, date, client_tier}} doc  the document being priced
 * @returns the matching card, or null when nothing covers the date
 *
 * Tier precedence: a card for the document's own tier wins; failing that, the
 * default-tier (null) card applies. Within a tier, the row whose
 * [effective_from, effective_to] window (both ends inclusive, effective_to null
 * = open-ended) covers the date wins; ties break on the latest effective_from.
 *
 * A date before every window returns null rather than the earliest rate: there
 * was no agreed rate then, and inventing one is worse than refusing.
 */
export function resolveRate(cards, { product_id, date, client_tier = null } = {}) {
  if (!isIsoDate(date)) bad('document date must be an ISO calendar date (YYYY-MM-DD)');
  const tier = (client_tier && String(client_tier).trim()) || null;

  const covers = c =>
    c.product_id === product_id &&
    (c.is_active === 1 || c.is_active === undefined) &&
    c.effective_from <= date &&
    (c.effective_to === null || c.effective_to === undefined || c.effective_to >= date);

  // Latest window first, so the most recent applicable rate is taken.
  const pick = wantTier => cards
    .filter(c => covers(c) && (c.client_tier ?? null) === wantTier)
    .sort((a, b) => (a.effective_from < b.effective_from ? 1 : -1))[0] ?? null;

  if (tier !== null) {
    const named = pick(tier);
    if (named) return named;
  }
  return pick(null);
}


/**
 * Resolve the TDS section/rate applicable to a document (CA answer Q4, seeded
 * in migration 0011). Pure and read-only — this never posts and never computes
 * a deduction amount: the client deducts and tests thresholds, we only surface
 * the applicable rate for display/reconciliation.
 *
 * @param sections rows shaped like tds_section_master (section_code, payee_type,
 *                 rate_bps, effective_from, inclusive effective_to or null).
 * @param {{section_code, date, payee_type}} doc
 * @param override optional client_tds_override row (s.197 certificate). When it
 *        matches the section and its [valid_from, valid_to] window covers the
 *        date, its rate replaces the master rate and the result is flagged
 *        `overridden: true`.
 * @returns the matching section row (optionally overridden), or null when no
 *          window covers the date.
 *
 * Date and payee semantics mirror resolveRate: inclusive window, latest
 * effective_from wins, a row with payee_type 'any' matches any payee.
 */
export function resolveTds(sections, { section_code, date, payee_type = 'any' } = {}, override = null) {
  if (!isIsoDate(date)) bad('document date must be an ISO calendar date (YYYY-MM-DD)');

  const covers = s =>
    s.section_code === section_code &&
    (s.payee_type === 'any' || s.payee_type === payee_type) &&
    s.effective_from <= date &&
    (s.effective_to === null || s.effective_to === undefined || s.effective_to >= date);

  // Latest applicable window wins; a payee-specific row is preferred over 'any'.
  const match = sections
    .filter(covers)
    .sort((a, b) => {
      if (a.effective_from !== b.effective_from) return a.effective_from < b.effective_from ? 1 : -1;
      // Same start date: a specific payee_type beats 'any'.
      return (a.payee_type === 'any' ? 1 : 0) - (b.payee_type === 'any' ? 1 : 0);
    })[0] ?? null;

  if (!match) return null;

  // A section 197 lower/nil certificate overrides the master rate when it is for
  // this section and valid on the document date.
  if (
    override &&
    override.section_code === section_code &&
    isIsoDate(override.valid_from) && isIsoDate(override.valid_to) &&
    override.valid_from <= date && override.valid_to >= date &&
    Number.isInteger(override.override_rate_bps) && override.override_rate_bps >= 0
  ) {
    return { ...match, rate_bps: override.override_rate_bps, overridden: true };
  }

  return match;
}


/**
 * Posting gate (CA final determination 5). The posting engine must refuse any
 * service engagement type whose sign-off status is not exactly 'APPROVED'.
 * Anything else — PROPOSED, blank, a near-miss like 'approved' or a trailing
 * space — refuses. A posting path calls this before writing a service voucher.
 */
export function engagementPostingAllowed(status) {
  return status === 'APPROVED';
}

/**
 * Split a service advance into taxable value and GST (CA final determination 3).
 *
 * INCLUSIVE (default): the amount received already contains GST, so tax is
 * back-calculated as amount × rate / (100 + rate). Computed in integer paise
 * with the shared rounding rule; the TAX takes the remainder so taxable + tax
 * always re-sums to the received amount exactly (no lost paise).
 *
 * EXCLUSIVE: the amount IS the taxable value and tax is added on top.
 *
 * @param amountPaise integer paise (the received advance for INCLUSIVE, the
 *        quoted taxable value for EXCLUSIVE).
 * @param rateBps GST rate in basis points (1800 = 18%).
 * @param basis 'INCLUSIVE' | 'EXCLUSIVE'.
 * @returns {{taxable_paise, tax_paise, total_paise}}
 */
export function advanceTaxSplit(amountPaise, rateBps, basis) {
  if (!Number.isInteger(amountPaise) || amountPaise < 0) bad('amount must be a non-negative integer in paise');
  if (!Number.isInteger(rateBps) || rateBps < 0) bad('rate_bps must be a non-negative integer');
  if (basis !== 'INCLUSIVE' && basis !== 'EXCLUSIVE') bad("basis must be 'INCLUSIVE' or 'EXCLUSIVE'");

  if (basis === 'EXCLUSIVE') {
    const tax = divRound(amountPaise * rateBps, 10000);
    return { taxable_paise: amountPaise, tax_paise: tax, total_paise: amountPaise + tax };
  }
  // INCLUSIVE: taxable = amount × 10000 / (10000 + rateBps); tax = remainder.
  const taxable = divRound(amountPaise * 10000, 10000 + rateBps);
  const tax = amountPaise - taxable;
  return { taxable_paise: taxable, tax_paise: tax, total_paise: amountPaise };
}
