/**
 * Project + timesheet capture support: validation for the Phase 3 Slice B
 * schema (migration 0010). Pure functions — no database, no posting.
 *
 * A project is an engagement with a budget and a lifecycle; a timesheet is a
 * logged block of billable or non-billable time against it. This module
 * validates the two capture shapes and normalises them. It creates no journal
 * entries: WIP / unbilled-revenue posting (Ind AS 115) is a later, separately
 * approved slice with open CA questions.
 *
 * Why validation is strict about integers and dates: minutes and money are
 * never float (the same rule the whole system follows), and a work date that is
 * only shape-checked could be a non-date like 2026-02-30 that sorts wrong and
 * corrupts a future WIP period. So both are validated for real existence.
 */

import { isIsoDate } from './services.js';

/** A project's lifecycle. Closed set, matching the 0010 CHECK. */
export const PROJECT_STATUSES = ['active', 'on_hold', 'completed', 'cancelled'];

/** Project code / service-item id shape — same family as items.js ids. */
const CODE_RE = /^[A-Za-z0-9][A-Za-z0-9_\-\/]{0,39}$/;
const ID_RE = /^[a-z0-9][a-z0-9_-]{0,62}$/;
const ENGAGEMENT_CODE_RE = /^[A-Z0-9][A-Z0-9_\-]{0,63}$/;

/** Paise ceiling shared with the rate card: 10 lakh rupees per unit of value. */
const MAX_PAISE = 100_000_000;
/** A single logged entry cannot exceed a long but finite day/stint. 24h = 1440. */
const MAX_MINUTES = 100_000;

class Invalid extends Error {}
const bad = msg => { throw new Invalid(msg); };

export { Invalid };

/**
 * Validate a project. Returns a normalised row; throws Invalid naming the field
 * so the admin screen can show something useful. On a partial (PATCH) only the
 * supplied fields are validated.
 */
export function validateProject(body, { partial = false } = {}) {
  if (body === null || typeof body !== 'object' || Array.isArray(body)) {
    bad('expected a project object');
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

  if (has('client_ref')) {
    const ref = String(body.client_ref).trim();
    if (ref.length > 128) bad('client_ref must be at most 128 chars');
    out.client_ref = ref || null;
  } else if (!partial) {
    out.client_ref = null;
  }

  if (has('engagement_type_code')) {
    if (typeof body.engagement_type_code !== 'string' ||
        !ENGAGEMENT_CODE_RE.test(body.engagement_type_code)) {
      bad('engagement_type_code must be a valid service engagement code');
    }
    out.engagement_type_code = body.engagement_type_code;
  } else if (!partial) {
    out.engagement_type_code = null;
  }

  if (has('budget_paise')) {
    // Integer paise. A float budget is the start of a rounding bug. Zero is a
    // valid budget (a pro-bono engagement); negative is not.
    if (!Number.isInteger(body.budget_paise) || body.budget_paise < 0 || body.budget_paise > MAX_PAISE) {
      bad('budget_paise must be a non-negative integer in paise (max 10 lakh rupees)');
    }
    out.budget_paise = body.budget_paise;
  } else if (!partial) {
    out.budget_paise = null;
  }

  if (has('start_date')) {
    if (!isIsoDate(body.start_date)) bad('start_date must be an ISO calendar date (YYYY-MM-DD)');
    out.start_date = body.start_date;
  } else if (!partial) {
    out.start_date = null;
  }

  if (has('end_date')) {
    if (!isIsoDate(body.end_date)) bad('end_date must be an ISO calendar date (YYYY-MM-DD)');
    out.end_date = body.end_date;
  } else if (!partial) {
    out.end_date = null;
  }

  // A window cannot end before it starts. Only checkable when both are known in
  // this request; for a partial that touches only one end the DB CHECK still
  // guards the stored pair.
  const from = out.start_date ?? (has('start_date') ? body.start_date : null);
  const to = out.end_date ?? (has('end_date') ? body.end_date : null);
  if (isIsoDate(from) && isIsoDate(to) && to < from) {
    bad('end_date cannot be before start_date');
  }

  if (has('status')) {
    if (typeof body.status !== 'string' || !PROJECT_STATUSES.includes(body.status)) {
      bad(`status must be one of: ${PROJECT_STATUSES.join(', ')}`);
    }
    out.status = body.status;
  } else if (!partial) {
    out.status = 'active';
  }

  if (has('cost_center')) {
    const cc = String(body.cost_center).trim();
    if (cc.length > 64) bad('cost_center must be at most 64 chars');
    out.cost_center = cc || null;
  } else if (!partial) {
    out.cost_center = null;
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

/**
 * Validate a timesheet entry. Returns a normalised row; throws Invalid naming
 * the field.
 *
 * Minutes are an integer, never float. rate_paise is a nullable snapshot: a
 * non-billable entry carries no rate, and a billable one carries the rate
 * resolved from the effective rate card at capture, frozen so a later rate
 * change never reprices logged time.
 */
export function validateTimesheet(body) {
  if (body === null || typeof body !== 'object' || Array.isArray(body)) {
    bad('expected a timesheet object');
  }
  const out = {};
  const has = k => body[k] !== undefined && body[k] !== null;

  if (!Number.isInteger(body.project_id) || body.project_id <= 0) {
    bad('project_id must be a positive integer');
  }
  out.project_id = body.project_id;

  if (has('service_item_id')) {
    if (typeof body.service_item_id !== 'string' || !ID_RE.test(body.service_item_id)) {
      bad('service_item_id must be a valid service item id');
    }
    out.service_item_id = body.service_item_id;
  } else {
    out.service_item_id = null;
  }

  if (!isIsoDate(body.work_date)) bad('work_date must be an ISO calendar date (YYYY-MM-DD)');
  out.work_date = body.work_date;

  if (!Number.isInteger(body.minutes) || body.minutes <= 0 || body.minutes > MAX_MINUTES) {
    bad(`minutes must be a positive integer (max ${MAX_MINUTES})`);
  }
  out.minutes = body.minutes;

  // billable defaults to true; an explicit value must be a real boolean/0-1.
  if (has('billable')) {
    const b = body.billable;
    if (b === true || b === 1) out.billable = 1;
    else if (b === false || b === 0) out.billable = 0;
    else bad('billable must be a boolean');
  } else {
    out.billable = 1;
  }

  if (has('rate_paise')) {
    if (!Number.isInteger(body.rate_paise) || body.rate_paise < 0 || body.rate_paise > MAX_PAISE) {
      bad('rate_paise must be a non-negative integer in paise (max 10 lakh rupees)');
    }
    // A non-billable entry has nothing to bill, so a rate on it is a mistake.
    if (out.billable === 0 && body.rate_paise > 0) {
      bad('a non-billable entry cannot carry a positive rate');
    }
    out.rate_paise = body.rate_paise;
  } else {
    out.rate_paise = null;
  }

  if (has('actor_id')) {
    const actor = String(body.actor_id).trim();
    if (actor.length > 128) bad('actor_id must be at most 128 chars');
    out.actor_id = actor || null;
  } else {
    out.actor_id = null;
  }

  if (has('narration')) {
    const n = String(body.narration);
    if (n.length > 500) bad('narration must be at most 500 chars');
    out.narration = n;
  } else {
    out.narration = null;
  }

  return out;
}
