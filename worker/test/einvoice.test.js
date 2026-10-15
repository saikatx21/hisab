/**
 * Provider-neutral e-invoice source identity tests.
 * No provider, threshold, IRN, QR, e-way, database or ledger is involved.
 */

import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  canonicalEInvoiceIdentity,
  classifyEInvoiceResponse,
  eInvoiceIdentityFingerprint,
  InvalidEInvoiceIdentity,
  normalizeEInvoiceIdentity,
} from '../src/einvoice.js';

const identity = (overrides = {}) => ({
  company_id: ' company-a ',
  gstin_id: 'gstin-1',
  source_type: 'sale',
  source_ref: 'SALE-001',
  document_number: 'A/26-27/0001',
  document_date: '2026-04-01',
  ...overrides,
});

test('normalizes an immutable source identity without accepting provider fields', () => {
  assert.deepEqual(normalizeEInvoiceIdentity(identity({ provider: 'must-not-be-stored' })), {
    company_id: 'company-a',
    gstin_id: 'gstin-1',
    source_type: 'sale',
    source_ref: 'SALE-001',
    document_number: 'A/26-27/0001',
    document_date: '2026-04-01',
  });
});

test('canonical identity ordering is stable and ignores unrelated input fields', () => {
  const first = canonicalEInvoiceIdentity(identity({ extra: 'one' }));
  const second = canonicalEInvoiceIdentity(identity({ extra: 'two', provider_status: 'accepted' }));
  assert.equal(first, second);
  assert.equal(
    first,
    '{"company_id":"company-a","gstin_id":"gstin-1","source_type":"sale","source_ref":"SALE-001","document_number":"A/26-27/0001","document_date":"2026-04-01"}',
  );
});

test('fingerprint is stable and changes when source identity changes', async () => {
  const one = await eInvoiceIdentityFingerprint(identity());
  const retry = await eInvoiceIdentityFingerprint(identity());
  const differentDocument = await eInvoiceIdentityFingerprint(identity({ source_ref: 'SALE-002' }));

  assert.match(one, /^[0-9a-f]{64}$/);
  assert.equal(one, retry);
  assert.notEqual(one, differentDocument);
});

test('invalid or missing identity fields fail before any provider work', () => {
  for (const [field, value] of [
    ['company_id', ''],
    ['gstin_id', null],
    ['source_type', 'SALE'],
    ['source_ref', '   '],
    ['document_number', 123],
    ['document_date', '2026-02-30'],
  ]) {
    assert.throws(
      () => normalizeEInvoiceIdentity(identity({ [field]: value })),
      InvalidEInvoiceIdentity,
      field,
    );
  }
});

test('source type remains provider-neutral but safely bounded', () => {
  assert.equal(normalizeEInvoiceIdentity(identity({ source_type: 'service_invoice' })).source_type, 'service_invoice');
  assert.equal(normalizeEInvoiceIdentity(identity({ source_type: 'credit-note' })).source_type, 'credit-note');
  assert.throws(
    () => normalizeEInvoiceIdentity(identity({ source_type: 'not approved yet' })),
    InvalidEInvoiceIdentity,
  );
});

test('response classification keeps compliance failures distinct from empty success', () => {
  assert.equal(classifyEInvoiceResponse({ httpStatus: 200 }), 'SUCCESS');
  assert.equal(classifyEInvoiceResponse({ httpStatus: 200, bodyValid: false }), 'MALFORMED_SUCCESS');
  assert.equal(classifyEInvoiceResponse({ httpStatus: 401 }), 'UNAUTHORIZED');
  assert.equal(classifyEInvoiceResponse({ httpStatus: 403 }), 'FORBIDDEN');
  assert.equal(classifyEInvoiceResponse({ httpStatus: 404 }), 'INTEGRATION_UNAVAILABLE');
  assert.equal(classifyEInvoiceResponse({ httpStatus: 409 }), 'IDEMPOTENCY_CONFLICT');
  assert.equal(classifyEInvoiceResponse({ httpStatus: 422 }), 'PROVIDER_VALIDATION');
  assert.equal(classifyEInvoiceResponse({ httpStatus: 429 }), 'RATE_LIMITED');
  assert.equal(classifyEInvoiceResponse({ httpStatus: 503 }), 'PROVIDER_UNAVAILABLE');
});

test('response classification rejects impossible transport inputs', () => {
  assert.throws(() => classifyEInvoiceResponse({ httpStatus: 99 }), InvalidEInvoiceIdentity);
  assert.throws(() => classifyEInvoiceResponse({ httpStatus: 600 }), InvalidEInvoiceIdentity);
  assert.throws(() => classifyEInvoiceResponse({ httpStatus: 200, bodyValid: 'yes' }), InvalidEInvoiceIdentity);
});
