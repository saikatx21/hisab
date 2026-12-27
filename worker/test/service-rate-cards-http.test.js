/**
 * Service master + date-effective rate card routes, against the 0009 schema.
 *
 * No posting is exercised here: a rate card is master data. These tests prove
 * the routes validate, scope by company, enforce service-only semantics, and
 * resolve the rate valid on a document's own date.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
const migrations = [
  '0001_initial.sql',
  '0002_foundation.sql',
  '0003_items_images.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0025_core_catalog_company_scope.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0018_auth_users_sessions.sql', '0069_auth_session_refresh_tokens.sql', '0019_parties.sql',
  '0023_party_groups.sql',
  '0040_locations.sql', '0049_import_template_fields.sql',
  '0109_company_unit_library.sql',
  '0110_bank_reconciliation_adjustments.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t, companyId = 'default') {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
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
        for (const s of statements) results.push(await s.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) {
        sqlite.exec('ROLLBACK');
        throw error;
      }
    },
  };
  const env = { DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN };
  const call = (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const createConsulting = (f, extra = {}) => f.call('/items', {
  method: 'POST',
  body: {
    id: 'consulting', name: 'Consulting', kind: 'service', price: 0,
    gst_rate_bps: 1800, tax_code: '998311', unit: 'NA', ...extra,
  },
});

// --- service master --------------------------------------------------------

test('a service item carries a billing basis and lists under /services', async t => {
  const f = fixture(t);
  const created = await createConsulting(f, { billing_basis: 'hourly' });
  assert.equal(created.status, 201, await created.text());

  const list = await f.call('/services');
  assert.equal(list.status, 200);
  const services = await list.json();
  const row = services.find(s => s.id === 'consulting');
  assert.ok(row, 'consulting appears in the service catalog');
  assert.equal(row.billing_basis, 'hourly');

  // The two seeded demo services got their basis from the migration.
  assert.equal(services.find(s => s.id === 'delivery')?.billing_basis, 'fixed');
  assert.equal(services.find(s => s.id === 'catering')?.billing_basis, 'milestone');
});

test('billing_basis is rejected on a good', async t => {
  const f = fixture(t);
  const r = await f.call('/items', {
    method: 'POST',
    body: {
      id: 'widget', name: 'Widget', kind: 'good', price: 10000,
      gst_rate_bps: 1800, tax_code: '8471', unit: 'PCS', billing_basis: 'hourly',
    },
  });
  assert.equal(r.status, 400, await r.text());
});

test('an unknown billing_basis is rejected', async t => {
  const f = fixture(t);
  const r = await createConsulting(f, { billing_basis: 'weekly' });
  assert.equal(r.status, 400, await r.text());
});

test('billing_basis can be patched onto an existing service', async t => {
  const f = fixture(t);
  await createConsulting(f);
  const patch = await f.call('/items/consulting', {
    method: 'PATCH', body: { billing_basis: 'retainer' },
  });
  assert.equal(patch.status, 200, await patch.text());
  const row = f.sqlite.prepare("SELECT billing_basis FROM products WHERE id='consulting'").get();
  assert.equal(row.billing_basis, 'retainer');
});

// --- rate cards ------------------------------------------------------------

test('a rate card can be created against a service and listed', async t => {
  const f = fixture(t);
  await createConsulting(f, { billing_basis: 'hourly' });
  const r = await f.call('/service-rate-cards', {
    method: 'POST',
    body: {
      product_id: 'consulting', rate_paise: 500000, rate_unit: 'per_hour',
      effective_from: '2026-04-01',
    },
  });
  assert.equal(r.status, 201, await r.text());

  const list = await (await f.call('/service-rate-cards?product_id=consulting')).json();
  assert.equal(list.length, 1);
  assert.equal(list[0].rate_paise, 500000);
  assert.equal(list[0].client_tier, null);
  assert.equal(list[0].effective_to, null);
});

test('a rate card against a good or unknown id is refused', async t => {
  const f = fixture(t);
  await f.call('/items', {
    method: 'POST',
    body: { id: 'widget', name: 'Widget', kind: 'good', price: 10000, gst_rate_bps: 1800, tax_code: '8471', unit: 'PCS' },
  });
  const onGood = await f.call('/service-rate-cards', {
    method: 'POST',
    body: { product_id: 'widget', rate_paise: 1000, rate_unit: 'per_hour', effective_from: '2026-04-01' },
  });
  assert.equal(onGood.status, 400, await onGood.text());

  const onUnknown = await f.call('/service-rate-cards', {
    method: 'POST',
    body: { product_id: 'ghost', rate_paise: 1000, rate_unit: 'per_hour', effective_from: '2026-04-01' },
  });
  assert.equal(onUnknown.status, 404, await onUnknown.text());
});

test('a second open-ended window for the same tier is a 409', async t => {
  const f = fixture(t);
  await createConsulting(f, { billing_basis: 'hourly' });
  const first = await f.call('/service-rate-cards', {
    method: 'POST',
    body: { product_id: 'consulting', rate_paise: 400000, rate_unit: 'per_hour', effective_from: '2026-04-01' },
  });
  assert.equal(first.status, 201);
  const second = await f.call('/service-rate-cards', {
    method: 'POST',
    body: { product_id: 'consulting', rate_paise: 500000, rate_unit: 'per_hour', effective_from: '2026-07-01' },
  });
  assert.equal(second.status, 409, await second.text());
});

// --- date-effective resolution --------------------------------------------

test('resolution returns the rate valid on the document date', async t => {
  const f = fixture(t);
  await createConsulting(f, { billing_basis: 'hourly' });
  // Closed opening window, then an open-ended current rate.
  await f.call('/service-rate-cards', {
    method: 'POST',
    body: { product_id: 'consulting', rate_paise: 400000, rate_unit: 'per_hour', effective_from: '2026-04-01', effective_to: '2026-06-30' },
  });
  await f.call('/service-rate-cards', {
    method: 'POST',
    body: { product_id: 'consulting', rate_paise: 500000, rate_unit: 'per_hour', effective_from: '2026-07-01' },
  });

  const june = await (await f.call('/service-rate-cards/resolve?product_id=consulting&date=2026-05-15')).json();
  assert.equal(june.rate_paise, 400000, 'May bills at the opening rate');

  const august = await (await f.call('/service-rate-cards/resolve?product_id=consulting&date=2026-08-15')).json();
  assert.equal(august.rate_paise, 500000, 'August bills at the raised rate');

  const before = await f.call('/service-rate-cards/resolve?product_id=consulting&date=2026-01-01');
  assert.equal(before.status, 404, 'no rate before any window');
});

test('resolution prefers a named tier and falls back to default', async t => {
  const f = fixture(t);
  await createConsulting(f, { billing_basis: 'hourly' });
  await f.call('/service-rate-cards', {
    method: 'POST',
    body: { product_id: 'consulting', rate_paise: 400000, rate_unit: 'per_hour', effective_from: '2026-04-01' },
  });
  await f.call('/service-rate-cards', {
    method: 'POST',
    body: { product_id: 'consulting', client_tier: 'wholesale', rate_paise: 350000, rate_unit: 'per_hour', effective_from: '2026-04-01' },
  });

  const wholesale = await (await f.call('/service-rate-cards/resolve?product_id=consulting&date=2026-05-15&client_tier=wholesale')).json();
  assert.equal(wholesale.rate_paise, 350000);
  const dealer = await (await f.call('/service-rate-cards/resolve?product_id=consulting&date=2026-05-15&client_tier=dealer')).json();
  assert.equal(dealer.rate_paise, 400000, 'unknown tier falls back to default');
});

// --- deactivation and tenant/token boundaries ------------------------------

test('a deactivated rate card drops out of resolution', async t => {
  const f = fixture(t);
  await createConsulting(f, { billing_basis: 'hourly' });
  await f.call('/service-rate-cards', {
    method: 'POST',
    body: { product_id: 'consulting', rate_paise: 400000, rate_unit: 'per_hour', effective_from: '2026-04-01' },
  });
  const id = f.sqlite.prepare('SELECT id FROM service_rate_cards ORDER BY id DESC LIMIT 1').get().id;

  const del = await f.call(`/service-rate-cards/${id}`, { method: 'DELETE' });
  assert.equal(del.status, 200, await del.text());

  const after = await f.call('/service-rate-cards/resolve?product_id=consulting&date=2026-05-15');
  assert.equal(after.status, 404, 'resolution ignores the deactivated card');
});

test('the till token cannot create a rate card', async t => {
  const f = fixture(t);
  await createConsulting(f, { billing_basis: 'hourly' });
  const r = await f.call('/service-rate-cards', {
    token: TOKEN,
    method: 'POST',
    body: { product_id: 'consulting', rate_paise: 400000, rate_unit: 'per_hour', effective_from: '2026-04-01' },
  });
  assert.ok(r.status === 401 || r.status === 403, `till write must be denied, got ${r.status}`);
});

test('rate cards are scoped to the company that created them', async t => {
  const f = fixture(t, 'shop-a');
  await createConsulting(f, { billing_basis: 'hourly' });
  await f.call('/service-rate-cards', {
    method: 'POST',
    body: { product_id: 'consulting', rate_paise: 400000, rate_unit: 'per_hour', effective_from: '2026-04-01' },
  });

  // Same DB, different company context: must not see shop-a's card.
  f.env.COMPANY_ID = 'shop-b';
  const list = await (await f.call('/service-rate-cards?product_id=consulting')).json();
  assert.equal(list.length, 0, 'another company sees none of shop-a cards');
  const resolve = await f.call('/service-rate-cards/resolve?product_id=consulting&date=2026-05-15');
  assert.equal(resolve.status, 404);
});
