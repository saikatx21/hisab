import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const migration = readFileSync(
  new URL('../migrations/0024_einvoice_evidence.sql', import.meta.url),
  'utf8',
);
const ADMIN = 'admin-token';
const TILL = 'till-token';

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  sqlite.exec(migration);
  t.after(() => sqlite.close());

  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { return sqlite.prepare(sql).get(...params) ?? null; },
      async run() { return sqlite.prepare(sql).run(...params); },
    };
  }

  const DB = {
    prepare: sql => statement(sql),
    async batch(statements) {
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const statementToRun of statements) results.push(await statementToRun.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) {
        sqlite.exec('ROLLBACK');
        throw error;
      }
    },
  };

  const env = {
    DB,
    POS_TOKEN: TILL,
    POS_ADMIN_TOKEN: ADMIN,
    COMPANY_ID: 'alpha',
  };
  const call = (path, { token = ADMIN, method = 'GET' } = {}) => {
    const headers = new Headers();
    if (token !== null) headers.set('Authorization', `Bearer ${token}`);
    return worker.fetch(new Request(`https://worker.test${path}`, { method, headers }), env);
  };
  return { sqlite, call };
}

function seed(sqlite) {
  sqlite.prepare(
    `INSERT INTO e_invoice_documents
      (company_id, gstin_id, source_type, source_ref, document_number,
       document_date, applicability_snapshot, canonical_request_hash, current_status)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`
  ).run('alpha', 'gstin-alpha', 'sale', 'sale-1', 'INV-1', '2026-10-01',
    'config-v1', 'hash-1', 'accepted');
  sqlite.prepare(
    `INSERT INTO e_invoice_documents
      (company_id, source_type, source_ref, document_number, document_date, current_status)
     VALUES (?, ?, ?, ?, ?, ?)`
  ).run('beta', 'sale', 'sale-other', 'INV-OTHER', '2026-10-02', 'accepted');
  sqlite.prepare(
    `INSERT INTO e_invoice_documents
      (company_id, source_type, source_ref, document_number, document_date, current_status)
     VALUES (?, ?, ?, ?, ?, ?)`
  ).run('alpha', 'service_invoice', 'service-2', 'SV-2', '2026-09-30', 'rejected');

  sqlite.prepare(
    `INSERT INTO e_invoice_attempts
      (document_id, attempt_no, idempotency_key, provider_code,
       provider_schema_version, provider_request_id, request_hash, http_status,
       provider_status_code, provider_message, irn, ack_number, ack_date,
       signed_qr_reference, raw_response_reference, retryable)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
  ).run(1, 1, 'idem-1', 'provider-neutral', 'schema-1', 'request-1', 'request-hash-1',
    200, 'accepted', 'accepted by provider', 'irn-1', 'ack-1', '2026-10-01',
    'r2://qr/1', 'r2://raw/1', 0);
  sqlite.prepare(
    `INSERT INTO e_invoice_events
      (document_id, attempt_id, event_type, status, event_reference, details)
     VALUES (?, ?, ?, ?, ?, ?)`
  ).run(1, 1, 'accepted', 'accepted', 'event-1', '{"sensitive":"omit"}');
}

test('e-invoice register is admin-only and company-scoped', async t => {
  const f = fixture(t);
  seed(f.sqlite);

  assert.equal((await f.call('/compliance/e-invoices', { token: TILL })).status, 401);

  const response = await f.call('/compliance/e-invoices?limit=10');
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.count, 2);
  assert.deepEqual(body.documents.map(row => row.source_ref), ['sale-1', 'service-2']);
  assert.ok(body.documents.every(row => row.source_ref !== 'sale-other'));

  const filtered = await f.call('/compliance/e-invoices?source_type=service_invoice&status=rejected');
  assert.deepEqual((await filtered.json()).documents.map(row => row.source_ref), ['service-2']);
});

test('e-invoice detail returns redacted evidence and hides other companies', async t => {
  const f = fixture(t);
  seed(f.sqlite);

  const response = await f.call('/compliance/e-invoices/1');
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.document.source_ref, 'sale-1');
  assert.equal(body.attempts[0].irn, 'irn-1');
  assert.equal(body.attempts[0].provider_request_id, 'request-1');
  assert.equal(body.events[0].event_reference, 'event-1');
  assert.equal(JSON.stringify(body).includes('r2://raw/1'), false);
  assert.equal(JSON.stringify(body).includes('r2://qr/1'), false);
  assert.equal(JSON.stringify(body).includes('sensitive'), false);

  assert.equal((await f.call('/compliance/e-invoices/2')).status, 404);
  assert.equal((await f.call('/compliance/e-invoices/not-an-id')).status, 400);
  assert.equal((await f.call('/compliance/e-invoices/999')).status, 404);
});

test('e-invoice attempts and events are append-only evidence', t => {
  const f = fixture(t);
  seed(f.sqlite);

  assert.throws(
    () => f.sqlite.prepare('UPDATE e_invoice_attempts SET provider_message = ? WHERE id = 1').run('changed'),
    /append-only/,
  );
  assert.throws(
    () => f.sqlite.prepare('DELETE FROM e_invoice_events WHERE id = 1').run(),
    /append-only/,
  );
});
