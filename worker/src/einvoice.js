/**
 * Provider-neutral e-invoice identity primitives.
 *
 * This module does not know an IRP/GSP schema, decide applicability, generate
 * an IRN, build a QR payload, call a provider, or post a voucher. It only
 * canonicalizes the immutable source-document identity that a future
 * submission/evidence table can use for idempotency and audit fingerprints.
 */

import { isIsoDate } from './services.js';

class InvalidEInvoiceIdentity extends Error {}
export { InvalidEInvoiceIdentity };

const bad = message => { throw new InvalidEInvoiceIdentity(message); };
const SOURCE_TYPE_RE = /^[a-z][a-z0-9_:-]{0,39}$/;

const requiredText = (value, field, max) => {
  if (typeof value !== 'string') bad(`${field} must be a string`);
  const normalized = value.trim();
  if (!normalized) bad(`${field} is required`);
  if (normalized.length > max) bad(`${field} must be at most ${max} characters`);
  return normalized;
};

/**
 * Normalize only the source identity. Provider payload fields are deliberately
 * not accepted here because their schema is still awaiting provider/CA review.
 */
export function normalizeEInvoiceIdentity(input) {
  if (input === null || typeof input !== 'object' || Array.isArray(input)) {
    bad('expected an e-invoice source identity object');
  }

  const companyId = requiredText(input.company_id, 'company_id', 128);
  const gstinId = requiredText(input.gstin_id, 'gstin_id', 128);
  const sourceType = requiredText(input.source_type, 'source_type', 40);
  if (!SOURCE_TYPE_RE.test(sourceType)) {
    bad('source_type must contain lowercase letters, digits, _, :, or -');
  }
  const sourceRef = requiredText(input.source_ref, 'source_ref', 255);
  const documentNumber = requiredText(input.document_number, 'document_number', 64);
  const documentDate = requiredText(input.document_date, 'document_date', 10);
  if (!isIsoDate(documentDate)) bad('document_date must be an ISO calendar date (YYYY-MM-DD)');

  return {
    company_id: companyId,
    gstin_id: gstinId,
    source_type: sourceType,
    source_ref: sourceRef,
    document_number: documentNumber,
    document_date: documentDate,
  };
}

/** Stable JSON used for an idempotency/fingerprint boundary. */
export function canonicalEInvoiceIdentity(input) {
  return JSON.stringify(normalizeEInvoiceIdentity(input));
}

/** SHA-256 fingerprint of the immutable source identity, as lowercase hex. */
export async function eInvoiceIdentityFingerprint(input) {
  const canonical = canonicalEInvoiceIdentity(input);
  const digest = await crypto.subtle.digest(
    'SHA-256',
    new TextEncoder().encode(canonical),
  );
  return [...new Uint8Array(digest)]
    .map(value => value.toString(16).padStart(2, '0'))
    .join('');
}

/**
 * Classify transport-level outcomes without treating failures as an empty
 * compliance register. The provider-specific body/status mapping remains a
 * later contract decision.
 */
export function classifyEInvoiceResponse({ httpStatus, bodyValid = true } = {}) {
  if (!Number.isInteger(httpStatus) || httpStatus < 100 || httpStatus > 599) {
    bad('httpStatus must be an integer from 100 to 599');
  }
  if (typeof bodyValid !== 'boolean') bad('bodyValid must be boolean');

  if (httpStatus >= 200 && httpStatus < 300) {
    return bodyValid ? 'SUCCESS' : 'MALFORMED_SUCCESS';
  }
  if (httpStatus === 400) return 'INVALID_REQUEST';
  if (httpStatus === 401) return 'UNAUTHORIZED';
  if (httpStatus === 403) return 'FORBIDDEN';
  if (httpStatus === 404) return 'INTEGRATION_UNAVAILABLE';
  if (httpStatus === 409) return 'IDEMPOTENCY_CONFLICT';
  if (httpStatus === 422) return 'PROVIDER_VALIDATION';
  if (httpStatus === 429) return 'RATE_LIMITED';
  if (httpStatus >= 500) return 'PROVIDER_UNAVAILABLE';
  return 'TRANSPORT_ERROR';
}
