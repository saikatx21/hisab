/**
 * UPI payment-URI builder. Pure functions — no database, no posting, no network.
 *
 * This produces the standard BHIM/UPI deep link that a payer's app turns into a
 * scannable QR for over-the-counter collection:
 *
 *   upi://pay?pa=<vpa>&pn=<payee name>&am=<rupees.paise>&cu=INR&tn=<note>&tr=<ref>
 *
 * It intentionally does NOT confirm or capture a payment. Rendering the QR, and
 * actually receiving the money, are separate: a UPI collection still flows
 * through the existing `payment_mode: upi` path at POST /sales, which settles to
 * Bank. Generating this string is just a convenience so the counter can show a
 * QR for the exact bill amount.
 *
 * Why the amount is built from integer paise as a string: UPI's `am` field is
 * rupees with two decimals (e.g. 118.00). The whole system stores money as
 * integer paise and never uses float, so the rupee string is assembled by
 * integer division — a binary float divide would eventually show 118.0000001.
 */

/**
 * A UPI VPA is `name@handle`. The address part allows letters, digits and
 * . _ - ; the handle is an alphanumeric PSP suffix. Exactly one '@'. This is a
 * shape check, not a liveness/registry check — the payer's app validates the
 * handle for real.
 */
const VPA_RE = /^[a-z0-9][a-z0-9._-]{1,}@[a-z0-9]{2,}$/i;

class Invalid extends Error {}
const bad = msg => { throw new Invalid(msg); };

export { Invalid };

/**
 * Validate and normalise a UPI VPA. Returns the lower-cased, trimmed VPA (UPI
 * addresses are case-insensitive). Throws Invalid on anything malformed.
 */
export function validateUpiVpa(vpa) {
  if (typeof vpa !== 'string') bad('vpa must be a string');
  const v = vpa.trim().toLowerCase();
  if (!VPA_RE.test(v) || v.split('@').length !== 2) {
    bad('vpa must look like name@handle');
  }
  return v;
}

/** Integer paise -> "rupees.paise" string, exact, no float divide. */
function rupeeString(paise) {
  if (!Number.isInteger(paise)) bad('amountPaise must be an integer in paise');
  if (paise <= 0) bad('amountPaise must be positive');
  if (!Number.isSafeInteger(paise)) bad('amountPaise is outside the safe integer range');
  return `${Math.floor(paise / 100)}.${String(paise % 100).padStart(2, '0')}`;
}

/**
 * Build a canonical UPI payment URI. Every value is URL-encoded, so a payee
 * name or note containing spaces, '&', '#' or '=' cannot corrupt the query.
 *
 * @param vpa         merchant VPA (name@handle)
 * @param payeeName   human payee name shown in the payer's app
 * @param amountPaise positive integer paise
 * @param note        optional transaction note (tn)
 * @param txnRef      optional merchant transaction reference (tr)
 */
export function buildUpiUri({ vpa, payeeName, amountPaise, note, txnRef } = {}) {
  const pa = validateUpiVpa(vpa);

  if (typeof payeeName !== 'string' || !payeeName.trim()) {
    bad('payeeName is required');
  }
  const pn = payeeName.trim();
  if (pn.length > 100) bad('payeeName must be at most 100 chars');

  const am = rupeeString(amountPaise);

  const parts = [
    ['pa', pa],
    ['pn', pn],
    ['am', am],
    ['cu', 'INR'],
  ];
  if (note !== undefined && note !== null && String(note).trim()) {
    const tn = String(note).trim();
    if (tn.length > 160) bad('note must be at most 160 chars');
    parts.push(['tn', tn]);
  }
  if (txnRef !== undefined && txnRef !== null && String(txnRef).trim()) {
    const tr = String(txnRef).trim();
    if (tr.length > 64) bad('txnRef must be at most 64 chars');
    parts.push(['tr', tr]);
  }

  const query = parts
    .map(([k, v]) => `${k}=${encodeURIComponent(v)}`)
    .join('&');
  return `upi://pay?${query}`;
}
