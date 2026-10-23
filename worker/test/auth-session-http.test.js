import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql', '0009_service_rate_cards.sql',
  '0010_projects_timesheets.sql', '0011_service_posting_foundation.sql',
  '0012_service_billing_gating.sql', '0013_service_invoices.sql',
  '0014_service_receipts.sql', '0015_tds_receipts_26as.sql', '0016_service_wip.sql',
  '0024_einvoice_evidence.sql', '0025_auth_users_sessions.sql',
  '0026_auth_user_permissions.sql', '0027_entities_roles_memberships.sql',
  '0028_entity_user_permission_overrides.sql',
  '0029_entity_settings.sql',
  '0030_product_entity_scope.sql',
  '0031_sales_entity_scope.sql',
  '0032_stock_lot_entity_scope.sql',
  '0033_voucher_entity_scope.sql',
  '0034_invoice_series_entity_scope.sql',
  '0035_financial_year_lock_immutability.sql',
  '0036_customer_lookup_permission.sql',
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
        for (const statementToRun of statements) results.push(await statementToRun.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) {
        sqlite.exec('ROLLBACK');
        throw error;
      }
    },
  };
  const env = { DB, COMPANY_ID: companyId, POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN };
  const call = (path, { token, method = 'GET', body } = {}) => {
    const headers = new Headers();
    if (token) headers.set('Authorization', `Bearer ${token}`);
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

const register = (f, body, token) => f.call('/auth/register', { method: 'POST', body, token });
const login = (f, body) => f.call('/auth/login', { method: 'POST', body });
const createEntity = (f, token, legal_name = 'Saikat Trading') =>
  f.call('/entities', { method: 'POST', token, body: { legal_name } });
const selectEntity = (f, token, id) =>
  f.call(`/entities/${id}/select`, { method: 'POST', token });
const addUser = (f, token, body) =>
  f.call('/auth/users', { method: 'POST', token, body });

test('first named user is an owner and password/hash never appear in the response', async t => {
  const f = fixture(t);
  const response = await register(f, {
    username: 'founder', password: 'hunter2hunter', role: 'sales', display_name: 'Founder',
  });
  const body = await response.json();
  assert.equal(response.status, 201);
  assert.equal(body.role, 'account_owner');
  assert.equal(body.password, undefined);
  assert.equal(body.password_hash, undefined);

  const stored = f.sqlite.prepare('SELECT password_hash FROM auth_users WHERE username = ?').get('founder');
  assert.match(stored.password_hash, /^pbkdf2\$/);
});

test('login creates a session and /auth/me returns server-derived permissions', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const response = await login(f, { username: 'founder', password: 'hunter2hunter' });
  const body = await response.json();
  assert.equal(response.status, 200);
  assert.match(body.token, /^[0-9a-f]{64}$/);
  assert.equal(body.user.role, 'owner');
  assert.deepEqual(body.permissions, []);

  const me = await f.call('/auth/me', { token: body.token });
  assert.equal(me.status, 200);
  assert.deepEqual((await me.json()).permissions, []);
});

test('role permissions control e-invoice access on the server', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token)).json();
  await addUser(f, owner.token, { username: 'clerk', password: 'register11', role: 'sales' });
  const clerk = await (await login(f, { username: 'clerk', password: 'register11' })).json();
  await selectEntity(f, clerk.token, entity.entity.id);

  assert.equal((await f.call('/compliance/e-invoices', { token: clerk.token })).status, 403);
  const ownerRegister = await f.call('/compliance/e-invoices', { token: owner.token });
  assert.equal(ownerRegister.status, 200);
});

test('logout revokes a session while entity selection remains server-controlled', async t => {
  const f = fixture(t, 'company-a');
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const { token } = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();

  const entity = await (await createEntity(f, token)).json();
  assert.equal(entity.entity.legal_name, 'Saikat Trading');
  f.env.COMPANY_ID = 'company-b';
  assert.equal((await f.call('/auth/me', { token })).status, 200);
  f.env.COMPANY_ID = 'company-a';
  assert.equal((await f.call('/auth/logout', { method: 'POST', token })).status, 200);
  assert.equal((await f.call('/auth/me', { token })).status, 401);
});

test('bad credentials do not enumerate usernames and legacy credentials remain available', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const unknown = await login(f, { username: 'ghost', password: 'whatever8' });
  const wrong = await login(f, { username: 'founder', password: 'whatever8' });
  assert.equal(unknown.status, 401);
  assert.deepEqual(await unknown.json(), await wrong.json());
  assert.equal((await f.call('/shop', { token: TOKEN })).status, 200);
  assert.equal((await f.call('/settings', { token: ADMIN })).status, 200);
});

test('owner can manage users and grant a non-admin permission override', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  await createEntity(f, owner.token);
  await addUser(f, owner.token, { username: 'clerk', password: 'register11', role: 'sales' });
  const clerk = await (await login(f, { username: 'clerk', password: 'register11' })).json();
  await selectEntity(f, clerk.token, 1);

  const users = await f.call('/auth/users', { token: owner.token });
  assert.equal(users.status, 200);
  assert.equal((await users.json()).users.length, 2);

  const changed = await f.call('/auth/users/2/permissions', {
    method: 'PUT',
    token: owner.token,
    body: { grants: ['reports.view'], revokes: [] },
  });
  const changedBody = await changed.json();
  assert.equal(changed.status, 200, JSON.stringify(changedBody));
  assert.ok(changedBody.permissions.includes('reports.view'));

  const me = await f.call('/auth/me', { token: clerk.token });
  assert.ok((await me.json()).permissions.includes('reports.view'));
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM auth_audit_events').get().n, 3);
});

test('only an owner may grant admin.all, and user session revocation is immediate', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  await createEntity(f, owner.token);
  await addUser(f, owner.token, { username: 'manager', password: 'manager11', role: 'admin' });
  await addUser(f, owner.token, { username: 'clerk', password: 'register11', role: 'sales' });
  const manager = await (await login(f, { username: 'manager', password: 'manager11' })).json();
  const clerk = await (await login(f, { username: 'clerk', password: 'register11' })).json();
  await selectEntity(f, manager.token, 1);
  await selectEntity(f, clerk.token, 1);

  const createDenied = await addUser(f, manager.token, {
    username: 'deputy', password: 'deputy11', role: 'admin',
  }, manager.token);
  assert.equal(createDenied.status, 403);

  const denied = await f.call('/auth/users/3/permissions', {
    method: 'PUT', token: manager.token,
    body: { grants: ['admin.all'], revokes: [] },
  });
  assert.equal(denied.status, 403);

  const revoked = await f.call('/auth/users/3/revoke-sessions', {
    method: 'POST', token: owner.token,
  });
  assert.deepEqual(await revoked.json(), { revoked: 1 });
  assert.equal((await f.call('/auth/me', { token: clerk.token })).status, 401);
});

test('user management is session-only and entity-scoped', async t => {
  const f = fixture(t, 'company-a');
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  assert.equal((await f.call('/auth/users', { token: ADMIN })).status, 401);
  await createEntity(f, owner.token, 'Entity A');
  const second = await (await createEntity(f, owner.token, 'Entity B')).json();
  const users = await (await f.call('/auth/users', { token: owner.token })).json();
  assert.equal(second.entity.legal_name, 'Entity B');
  assert.equal(users.users.length, 1);
  assert.equal(users.users[0].username, 'founder');
});

test('settings stay isolated after switching entities', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const first = await (await createEntity(f, owner.token, 'Entity A')).json();
  const second = await (await createEntity(f, owner.token, 'Entity B')).json();

  await selectEntity(f, owner.token, first.entity.id);
  const firstUpdate = await f.call('/settings', {
    method: 'PUT', token: owner.token, body: { legal_name: 'Books A' },
  });
  assert.equal(firstUpdate.status, 200);
  const settingsAudit = f.sqlite.prepare(
    `SELECT actor_user_id, before_json, after_json
       FROM auth_audit_events
      WHERE company_id = ? AND action = 'settings.updated'`,
  ).get(first.entity.company_id);
  assert.equal(settingsAudit.actor_user_id, 1);
  assert.equal(JSON.parse(settingsAudit.before_json).legal_name, '');
  assert.equal(JSON.parse(settingsAudit.after_json).values.legal_name, 'Books A');

  await selectEntity(f, owner.token, second.entity.id);
  const secondUpdate = await f.call('/settings', {
    method: 'PUT', token: owner.token, body: { legal_name: 'Books B' },
  });
  assert.equal(secondUpdate.status, 200);

  await selectEntity(f, owner.token, first.entity.id);
  assert.equal((await (await f.call('/settings', { token: owner.token })).json()).legal_name, 'Books A');
  await selectEntity(f, owner.token, second.entity.id);
  assert.equal((await (await f.call('/settings', { token: owner.token })).json()).legal_name, 'Books B');
});

test('authentication audit is readable only inside the selected entity', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const first = await (await createEntity(f, owner.token, 'Entity A')).json();
  const second = await (await createEntity(f, owner.token, 'Entity B')).json();

  assert.equal((await f.call('/auth/audit', { token: ADMIN })).status, 401);
  await selectEntity(f, owner.token, first.entity.id);
  const firstAudit = await f.call('/auth/audit', { token: owner.token });
  const firstBody = await firstAudit.json();
  assert.equal(firstAudit.status, 200);
  assert.equal(firstBody.events.length, 1);
  assert.equal(firstBody.events[0].after.entity.legal_name, 'Entity A');
  assert.equal(firstBody.events[0].before_json, undefined);

  await selectEntity(f, owner.token, second.entity.id);
  const secondBody = await (await f.call('/auth/audit', { token: owner.token })).json();
  assert.equal(secondBody.events.length, 1);
  assert.equal(secondBody.events[0].after.entity.legal_name, 'Entity B');
  assert.equal((await f.call('/auth/audit?limit=0', { token: owner.token })).status, 400);
});

test('catalog items do not cross the selected entity boundary', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const first = await (await createEntity(f, owner.token, 'Entity A')).json();
  const second = await (await createEntity(f, owner.token, 'Entity B')).json();

  await selectEntity(f, owner.token, first.entity.id);
  const created = await f.call('/items', {
    method: 'POST', token: owner.token,
    body: { id: 'entity-a-item', name: 'Entity A Item', kind: 'good', price: 1000, gst_rate_bps: 0, tax_code: '1006', unit: 'PCS' },
  });
  assert.equal(created.status, 201, await created.text());
  const itemCreateAudit = f.sqlite.prepare(
    `SELECT actor_user_id, after_json FROM auth_audit_events
      WHERE company_id = ? AND action = 'catalog.item.created'`,
  ).get(first.entity.company_id);
  assert.equal(itemCreateAudit.actor_user_id, 1);
  assert.equal(JSON.parse(itemCreateAudit.after_json).item.id, 'entity-a-item');
  f.sqlite.prepare('UPDATE products SET image_key = ? WHERE id = ?').run('items/entity-a-item', 'entity-a-item');
  f.env.IMAGES = {
    async get(key) {
      assert.equal(key, 'items/entity-a-item');
      return {
        body: new Uint8Array([1, 2, 3]),
        httpEtag: 'entity-a-etag',
        writeHttpMetadata(headers) { headers.set('Content-Type', 'image/png'); },
      };
    },
  };
  const firstItems = await (await f.call('/items', { token: owner.token })).json();
  assert.equal(firstItems.some(item => item.id === 'entity-a-item'), true);

  await selectEntity(f, owner.token, second.entity.id);
  const secondItems = await (await f.call('/items', { token: owner.token })).json();
  assert.equal(secondItems.some(item => item.id === 'entity-a-item'), false);
  const crossEntityImage = await f.call(`/images/items/entity-a-item?t=${owner.token}`, { token: undefined });
  assert.equal(crossEntityImage.status, 404, await crossEntityImage.text());
  await selectEntity(f, owner.token, first.entity.id);
  const localImage = await f.call(`/images/items/entity-a-item?t=${owner.token}`, { token: undefined });
  assert.equal(localImage.status, 200, await localImage.text());
  await selectEntity(f, owner.token, second.entity.id);
  const crossEntityUpdate = await f.call('/items/entity-a-item', {
    method: 'PATCH', token: owner.token, body: { name: 'Entity B Must Not Rename' },
  });
  assert.equal(crossEntityUpdate.status, 404, await crossEntityUpdate.text());
  await selectEntity(f, owner.token, first.entity.id);
  const localUpdate = await f.call('/items/entity-a-item', {
    method: 'PATCH', token: owner.token, body: { name: 'Entity A Renamed' },
  });
  assert.equal(localUpdate.status, 200, await localUpdate.text());
  assert.equal(f.sqlite.prepare('SELECT name FROM products WHERE id = ?').get('entity-a-item').name, 'Entity A Renamed');
  const itemUpdateAudit = f.sqlite.prepare(
    `SELECT before_json, after_json FROM auth_audit_events
      WHERE company_id = ? AND action = 'catalog.item.updated'`,
  ).get(first.entity.company_id);
  assert.equal(JSON.parse(itemUpdateAudit.before_json).name, 'Entity A Item');
  assert.equal(JSON.parse(itemUpdateAudit.after_json).values.name, 'Entity A Renamed');
  await selectEntity(f, owner.token, second.entity.id);
  const crossEntitySale = await f.call('/sales', {
    method: 'POST', token: owner.token,
    body: { client_ref: 'entity-b-sale-1', source: 'web', total: 1000, items: [{ id: 'entity-a-item', qty: 1 }] },
  });
  assert.equal(crossEntitySale.status, 400, await crossEntitySale.text());
});

test('service product lookups do not cross the selected entity boundary', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const first = await (await createEntity(f, owner.token, 'Entity A')).json();
  const second = await (await createEntity(f, owner.token, 'Entity B')).json();

  await selectEntity(f, owner.token, first.entity.id);
  const service = await f.call('/items', {
    method: 'POST', token: owner.token,
    body: { id: 'entity-a-service', name: 'Entity A Service', kind: 'service', price: 1000, gst_rate_bps: 1800, tax_code: '9983', unit: 'NA' },
  });
  assert.equal(service.status, 201, await service.text());

  await selectEntity(f, owner.token, second.entity.id);
  const project = await f.call('/projects', {
    method: 'POST', token: owner.token,
    body: { code: 'ENTITY-B-PROJECT', name: 'Entity B Project' },
  });
  const projectBody = await project.json();
  assert.equal(project.status, 201, JSON.stringify(projectBody));
  const timesheet = await f.call('/timesheets', {
    method: 'POST', token: owner.token,
    body: {
      project_id: projectBody.id,
      service_item_id: 'entity-a-service', work_date: '2026-10-16', minutes: 60,
      billable: 1, rate_paise: 1000,
    },
  });
  assert.equal(timesheet.status, 404, await timesheet.text());
});

test('persisted sales do not cross selected entities and retry stays scoped', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const first = await (await createEntity(f, owner.token, 'Entity A')).json();
  const second = await (await createEntity(f, owner.token, 'Entity B')).json();

  await selectEntity(f, owner.token, first.entity.id);
  const created = await f.call('/items', {
    method: 'POST', token: owner.token,
    body: { id: 'entity-a-good', name: 'Entity A Good', kind: 'good', price: 1000, gst_rate_bps: 1800, tax_code: '1006', unit: 'PCS' },
  });
  assert.equal(created.status, 201, await created.text());
  f.sqlite.prepare(`INSERT INTO stock_lots
    (company_id, product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise)
    VALUES (?, 'entity-a-good', 1, 1, 500, 500)`).run(first.entity.company_id);

  const body = {
    client_ref: 'entity-a-sale-1', source: 'web', total: 1000,
    items: [{ id: 'entity-a-good', qty: 1 }],
  };
  const sale = await f.call('/sales', { method: 'POST', token: owner.token, body });
  assert.equal(sale.status, 201, await sale.text());
  const entityASale = f.sqlite.prepare('SELECT invoice_no FROM sales WHERE client_ref = ?').get(body.client_ref).invoice_no;

  await selectEntity(f, owner.token, second.entity.id);
  const entityBItem = await f.call('/items', {
    method: 'POST', token: owner.token,
    body: { id: 'entity-b-good', name: 'Entity B Good', kind: 'good', price: 1000, gst_rate_bps: 0, tax_code: '1006', unit: 'PCS' },
  });
  assert.equal(entityBItem.status, 201, await entityBItem.text());
  f.sqlite.prepare(`INSERT INTO stock_lots
    (company_id, product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise)
    VALUES (?, 'entity-b-good', 1, 1, 500, 500)`).run(second.entity.company_id);
  const entityBSale = await f.call('/sales', {
    method: 'POST', token: owner.token,
    body: { client_ref: 'entity-b-sale-1', source: 'web', total: 1000, items: [{ id: 'entity-b-good', qty: 1 }] },
  });
  assert.equal(entityBSale.status, 201, await entityBSale.text());
  const entityBSaleNo = f.sqlite.prepare('SELECT invoice_no FROM sales WHERE client_ref = ?').get('entity-b-sale-1').invoice_no;
  assert.equal(entityBSaleNo, entityASale);
  const history = await f.call('/sales?limit=500', { token: owner.token });
  assert.equal(history.status, 200);
  assert.equal((await history.json()).sales.some(row => row.client_ref === body.client_ref), false);
  const salesRegister = await (await f.call('/reports/sales-register', { token: owner.token })).json();
  assert.equal(salesRegister.documents.some(row => row.document_ref === body.client_ref), false);
  const gstr = await (await f.call('/reports/gstr1?period=102026', { token: owner.token })).json();
  assert.equal(gstr.data.b2cs.length, 1);
  assert.equal((await f.call(`/sales/${body.client_ref}`, { token: owner.token })).status, 404);
  assert.equal((await f.call(`/sales/${body.client_ref}?format=a4`, { token: owner.token })).status, 404);

  await selectEntity(f, owner.token, first.entity.id);
  const retry = await f.call('/sales', { method: 'POST', token: owner.token, body });
  const retryBody = await retry.json();
  assert.equal(retry.status, 200, JSON.stringify(retryBody));
  assert.equal(retryBody.duplicate, true);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM sales WHERE client_ref = ?').get(body.client_ref).n, 1);
});

test('stock reports do not cross the selected entity boundary', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const first = await (await createEntity(f, owner.token, 'Entity A')).json();
  const second = await (await createEntity(f, owner.token, 'Entity B')).json();

  await selectEntity(f, owner.token, first.entity.id);
  const created = await f.call('/items', {
    method: 'POST', token: owner.token,
    body: { id: 'entity-a-stock', name: 'Entity A Stock', kind: 'good', price: 1000, gst_rate_bps: 0, tax_code: '1006', unit: 'PCS' },
  });
  assert.equal(created.status, 201, await created.text());
  f.sqlite.prepare(`INSERT INTO stock_lots
    (company_id, product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise)
    VALUES (?, 'entity-a-stock', 3, 3, 900, 900)`).run(first.entity.company_id);
  const mismatched = await f.call('/items', {
    method: 'POST', token: owner.token,
    body: { id: 'entity-a-mismatched-lot', name: 'Entity A Mismatched Lot', kind: 'good', price: 1000, gst_rate_bps: 0, tax_code: '1006', unit: 'PCS' },
  });
  assert.equal(mismatched.status, 201, await mismatched.text());
  const mismatchedProduct = f.sqlite.prepare(
    'SELECT company_id, is_active FROM products WHERE id = ?',
  ).get('entity-a-mismatched-lot');
  assert.equal(mismatchedProduct.company_id, first.entity.company_id);
  assert.equal(mismatchedProduct.is_active, 1);
  f.sqlite.prepare(`INSERT INTO stock_lots
    (company_id, product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise)
    VALUES (?, 'entity-a-mismatched-lot', 5, 5, 5000, 5000)`).run(second.entity.company_id);
  const firstProductsResponse = await f.call('/products', { token: owner.token });
  const firstProducts = await firstProductsResponse.json();
  assert.equal(firstProductsResponse.status, 200, JSON.stringify(firstProducts));
  const firstProduct = firstProducts.find(item => item.id === 'entity-a-mismatched-lot');
  assert.ok(firstProduct, JSON.stringify(firstProducts));
  assert.equal(firstProduct.stock, 0);
  const firstItemsResponse = await f.call('/items', { token: owner.token });
  const firstItems = await firstItemsResponse.json();
  assert.equal(firstItemsResponse.status, 200, JSON.stringify(firstItems));
  const firstItem = firstItems.find(item => item.id === 'entity-a-mismatched-lot');
  assert.ok(firstItem, JSON.stringify(firstItems));
  assert.equal(firstItem.stock, 0);
  const deactivated = await f.call('/items/entity-a-mismatched-lot', {
    method: 'DELETE', token: owner.token,
  });
  assert.equal(deactivated.status, 200, await deactivated.text());
  const zeroCostItem = await f.call('/items', {
    method: 'POST', token: owner.token,
    body: { id: 'entity-a-zero-cost', name: 'Entity A Zero Cost', kind: 'good', price: 1000, gst_rate_bps: 0, tax_code: '1006', unit: 'PCS' },
  });
  assert.equal(zeroCostItem.status, 201, await zeroCostItem.text());
  f.sqlite.prepare(`INSERT INTO stock_lots
    (company_id, product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise)
    VALUES (?, 'entity-a-zero-cost', 1, 1, 0, 0)`).run(first.entity.company_id);
  const zeroCostLot = f.sqlite.prepare(
    'SELECT id FROM stock_lots WHERE product_id = ? AND company_id = ?',
  ).get('entity-a-zero-cost', first.entity.company_id);
  f.sqlite.prepare(`INSERT INTO sales
    (client_ref, source, total, items, company_id)
    VALUES ('entity-a-zero-cost-sale', 'web', 1000, ?, ?)`)
    .run(JSON.stringify([{ id: 'entity-a-zero-cost', qty: 1 }]), first.entity.company_id);
  const zeroCostLine = f.sqlite.prepare(`INSERT INTO sale_lines
    (sale_ref, product_id, name, kind, tax_code, unit, qty, price_paise, taxable_paise)
    VALUES ('entity-a-zero-cost-sale', 'entity-a-zero-cost', 'Entity A Zero Cost', 'good', '1006', 'PCS', 1, 1000, 1000)`)
    .run().lastInsertRowid;
  f.sqlite.prepare(`INSERT INTO cogs_allocations
    (sale_line_id, lot_id, qty, cost_paise, qty_returnable, cost_returnable_paise)
    VALUES (?, ?, 1, 0, 1, 0)`).run(zeroCostLine, zeroCostLot.id);

  const firstReport = await (await f.call('/reports/stock', { token: owner.token })).json();
  assert.equal(firstReport.items.some(item => item.id === 'entity-a-stock'), true);
  assert.equal(firstReport.items.find(item => item.id === 'entity-a-mismatched-lot').closing_qty, 0);
  await selectEntity(f, owner.token, second.entity.id);
  const secondReport = await (await f.call('/reports/stock', { token: owner.token })).json();
  assert.equal(secondReport.items.some(item => item.id === 'entity-a-stock'), false);
  assert.equal(secondReport.current_lots.some(item => item.id === 'entity-a-stock'), false);
  const secondProfitLoss = await (await f.call('/reports/profit-loss', { token: owner.token })).json();
  assert.equal(secondProfitLoss.zero_cost_opening_stock_caveat, false);
});

test('credit notes retain the selected entity and do not appear in another entity report', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const first = await (await createEntity(f, owner.token, 'Entity A')).json();
  const second = await (await createEntity(f, owner.token, 'Entity B')).json();

  await selectEntity(f, owner.token, first.entity.id);
  const created = await f.call('/items', {
    method: 'POST', token: owner.token,
    body: { id: 'entity-a-refund', name: 'Entity A Refund', kind: 'good', price: 1000, gst_rate_bps: 0, tax_code: '1006', unit: 'PCS' },
  });
  assert.equal(created.status, 201, await created.text());
  f.sqlite.prepare(`INSERT INTO stock_lots
    (company_id, product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise)
    VALUES (?, 'entity-a-refund', 1, 1, 500, 500)`).run(first.entity.company_id);
  const sale = await f.call('/sales', {
    method: 'POST', token: owner.token,
    body: { client_ref: 'entity-a-refund-sale', total: 1000, items: [{ id: 'entity-a-refund', qty: 1 }] },
  });
  assert.equal(sale.status, 201, await sale.text());
  const saleLine = f.sqlite.prepare('SELECT id FROM sale_lines WHERE sale_ref = ?').get('entity-a-refund-sale');

  const note = await f.call('/credit-notes', {
    method: 'POST', token: owner.token,
    body: {
      client_ref: 'entity-a-credit-note', original_sale_ref: 'entity-a-refund-sale',
      lines: [{ sale_line_id: saleLine.id, qty: 1 }], refund_mode: 'cash', tax_adjusted: 0,
    },
  });
  assert.equal(note.status, 201, await note.text());
  assert.equal(f.sqlite.prepare('SELECT company_id FROM credit_notes WHERE client_ref = ?').get('entity-a-credit-note').company_id, first.entity.company_id);

  await selectEntity(f, owner.token, second.entity.id);
  const report = await (await f.call('/reports/sales-register', { token: owner.token })).json();
  assert.equal(report.documents.some(row => row.document_ref === 'entity-a-credit-note'), false);
});

test('purchase register and supplier returns do not cross the selected entity boundary', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const first = await (await createEntity(f, owner.token, 'Entity A')).json();
  const second = await (await createEntity(f, owner.token, 'Entity B')).json();

  await selectEntity(f, owner.token, first.entity.id);
  const item = await f.call('/items', {
    method: 'POST', token: owner.token,
    body: { id: 'entity-a-purchase', name: 'Entity A Purchase', kind: 'good', price: 1000, gst_rate_bps: 0, tax_code: '1006', unit: 'PCS' },
  });
  assert.equal(item.status, 201, await item.text());
  const purchase = await f.call('/purchases', {
    method: 'POST', token: owner.token,
    body: {
      supplier_name: 'Entity A Supplier', supplier_inv_no: 'A-INV-1', payment_mode: 'credit',
      lines: [{ product_id: 'entity-a-purchase', qty: 2, taxable_paise: 1800, tax_paise: 0 }],
    },
  });
  assert.equal(purchase.status, 201, await purchase.text());
  const source = f.sqlite.prepare(
    'SELECT p.id AS purchase_id, pl.id AS purchase_line_id FROM purchases p JOIN purchase_lines pl ON pl.purchase_id = p.id WHERE p.supplier_inv_no = ?',
  ).get('A-INV-1');

  const firstRegister = await (await f.call('/reports/purchase-register', { token: owner.token })).json();
  assert.equal(firstRegister.purchases.some(row => row.supplier_inv_no === 'A-INV-1'), true);

  await selectEntity(f, owner.token, second.entity.id);
  const secondRegister = await (await f.call('/reports/purchase-register', { token: owner.token })).json();
  assert.equal(secondRegister.purchases.some(row => row.supplier_inv_no === 'A-INV-1'), false);
  const debitNote = await f.call('/debit-notes', {
    method: 'POST', token: owner.token,
    body: {
      client_ref: 'entity-b-cross-purchase-return', original_purchase_id: source.purchase_id,
      lines: [{ purchase_line_id: source.purchase_line_id, qty: 1 }],
      reason: 'wrong_item', note_date: '2026-10-08',
    },
  });
  assert.equal(debitNote.status, 404, await debitNote.text());
});

test('an admin can define an entity role and assign it without gaining owner access', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token)).json();
  await addUser(f, owner.token, { username: 'manager', password: 'manager11', role: 'admin' });
  await addUser(f, owner.token, { username: 'clerk', password: 'register11', role: 'sales' });
  const manager = await (await login(f, { username: 'manager', password: 'manager11' })).json();
  const clerk = await (await login(f, { username: 'clerk', password: 'register11' })).json();
  await selectEntity(f, manager.token, entity.entity.id);
  await selectEntity(f, clerk.token, entity.entity.id);

  const roleResponse = await f.call('/auth/roles', {
    method: 'POST', token: manager.token,
    body: { name: 'Billing Clerk', permissions: ['sales.read', 'reports.view'] },
  });
  const roleBody = await roleResponse.json();
  assert.equal(roleResponse.status, 201, JSON.stringify(roleBody));
  assert.equal(roleBody.role.permissions.includes('reports.view'), true);

  const assigned = await f.call('/auth/users/3/role', {
    method: 'PUT', token: manager.token,
    body: { role_id: roleBody.role.id },
  });
  assert.equal(assigned.status, 200, await assigned.text());
  const me = await (await f.call('/auth/me', { token: clerk.token })).json();
  assert.deepEqual(me.permissions.sort(), ['reports.view', 'sales.read'].sort());
  assert.equal(me.role, 'Billing Clerk');
});

test('custom role creation rolls back when its audit event cannot be written', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token, 'Atomic Roles')).json();
  f.sqlite.exec(`
    CREATE TRIGGER fail_role_create_audit
    BEFORE INSERT ON auth_audit_events
    WHEN NEW.action = 'role.created'
    BEGIN SELECT RAISE(ABORT, 'forced role create audit failure'); END;
  `);

  const response = await f.call('/auth/roles', {
    method: 'POST', token: owner.token,
    body: { name: 'Should Roll Back', permissions: ['reports.view'] },
  });
  assert.equal(response.status, 500);
  assert.equal(f.sqlite.prepare(
    'SELECT COUNT(*) AS n FROM auth_roles WHERE entity_id = ? AND name = ?',
  ).get(entity.entity.id, 'Should Roll Back').n, 0);
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_audit_events
      WHERE company_id = ? AND action = 'role.created'`,
  ).get(entity.entity.company_id).n, 0);
});

test('role permission changes roll back when their audit event cannot be written', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token, 'Atomic Role Permissions')).json();
  const created = await (await f.call('/auth/roles', {
    method: 'POST', token: owner.token,
    body: { name: 'Original Permissions', permissions: ['reports.view'] },
  })).json();
  f.sqlite.exec(`
    CREATE TRIGGER fail_role_permissions_audit
    BEFORE INSERT ON auth_audit_events
    WHEN NEW.action = 'role.permissions.updated'
    BEGIN SELECT RAISE(ABORT, 'forced role permissions audit failure'); END;
  `);

  const response = await f.call(`/auth/roles/${created.role.id}/permissions`, {
    method: 'PUT', token: owner.token,
    body: { permissions: ['sales.read'] },
  });
  assert.equal(response.status, 500);
  assert.deepEqual(f.sqlite.prepare(
    `SELECT permission_code FROM auth_role_permissions
      WHERE role_id = ? ORDER BY permission_code`,
  ).all(created.role.id).map(row => row.permission_code), ['reports.view']);
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_audit_events
      WHERE company_id = ? AND action = 'role.permissions.updated'`,
  ).get(entity.entity.company_id).n, 0);
});

test('entity role assignment rolls back when its audit event cannot be written', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token, 'Atomic Assignments')).json();
  await addUser(f, owner.token, { username: 'clerk', password: 'register11', role: 'sales' });
  const role = await (await f.call('/auth/roles', {
    method: 'POST', token: owner.token,
    body: { name: 'Billing Clerk', permissions: ['reports.view'] },
  })).json();
  const original = f.sqlite.prepare(
    'SELECT role_id FROM auth_entity_memberships WHERE entity_id = ? AND user_id = 2',
  ).get(entity.entity.id).role_id;
  f.sqlite.exec(`
    CREATE TRIGGER fail_role_assignment_audit
    BEFORE INSERT ON auth_audit_events
    WHEN NEW.action = 'entity.user.role.updated'
    BEGIN SELECT RAISE(ABORT, 'forced role assignment audit failure'); END;
  `);

  const response = await f.call('/auth/users/2/role', {
    method: 'PUT', token: owner.token,
    body: { role_id: role.role.id },
  });
  assert.equal(response.status, 500);
  assert.equal(f.sqlite.prepare(
    'SELECT role_id FROM auth_entity_memberships WHERE entity_id = ? AND user_id = 2',
  ).get(entity.entity.id).role_id, original);
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_audit_events
      WHERE company_id = ? AND action = 'entity.user.role.updated'`,
  ).get(entity.entity.company_id).n, 0);
});

test('permission overrides roll back when their audit event cannot be written', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token, 'Atomic Overrides')).json();
  await addUser(f, owner.token, { username: 'clerk', password: 'register11', role: 'sales' });
  f.sqlite.exec(`
    CREATE TRIGGER fail_permission_override_audit
    BEFORE INSERT ON auth_audit_events
    WHEN NEW.action = 'user.permissions.updated'
    BEGIN SELECT RAISE(ABORT, 'forced permission override audit failure'); END;
  `);

  const response = await f.call('/auth/users/2/permissions', {
    method: 'PUT', token: owner.token,
    body: { grants: ['reports.view'], revokes: [] },
  });
  assert.equal(response.status, 500);
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_entity_user_permission_overrides
      WHERE entity_id = ? AND user_id = 2`,
  ).get(entity.entity.id).n, 0);
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_audit_events
      WHERE company_id = ? AND action = 'user.permissions.updated'`,
  ).get(entity.entity.company_id).n, 0);
});

test('adding a user rolls back when its audit event cannot be written', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token, 'Atomic User Addition')).json();
  f.sqlite.exec(`
    CREATE TRIGGER fail_user_add_audit
    BEFORE INSERT ON auth_audit_events
    WHEN NEW.action = 'entity.user.added'
    BEGIN SELECT RAISE(ABORT, 'forced user add audit failure'); END;
  `);

  const response = await f.call('/auth/users', {
    method: 'POST', token: owner.token,
    body: { username: 'new-clerk', password: 'register11', role: 'sales' },
  });
  assert.equal(response.status, 500);
  assert.equal(f.sqlite.prepare(
    'SELECT COUNT(*) AS n FROM auth_users WHERE username = ?',
  ).get('new-clerk').n, 0);
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_entity_memberships m
      JOIN auth_users u ON u.id = m.user_id
      WHERE m.entity_id = ? AND u.username = ?`,
  ).get(entity.entity.id, 'new-clerk').n, 0);
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_audit_events
      WHERE company_id = ? AND action = 'entity.user.added'`,
  ).get(entity.entity.company_id).n, 0);
});

test('direct permission overrides stay isolated to the selected entity', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const first = await (await createEntity(f, owner.token, 'Entity A')).json();
  const second = await (await createEntity(f, owner.token, 'Entity B')).json();

  await selectEntity(f, owner.token, first.entity.id);
  await addUser(f, owner.token, { username: 'clerk', password: 'register11', role: 'sales' });
  await selectEntity(f, owner.token, second.entity.id);
  await addUser(f, owner.token, { username: 'clerk', role: 'sales' });

  const clerk = await (await login(f, { username: 'clerk', password: 'register11' })).json();
  await selectEntity(f, clerk.token, first.entity.id);
  await selectEntity(f, owner.token, first.entity.id);
  const override = await f.call('/auth/users/2/permissions', {
    method: 'PUT', token: owner.token, body: { grants: ['reports.gstr'], revokes: [] },
  });
  assert.equal(override.status, 200, await override.text());
  const firstMe = await (await f.call('/auth/me', { token: clerk.token })).json();
  assert.equal(firstMe.permissions.includes('reports.gstr'), true);

  await selectEntity(f, clerk.token, second.entity.id);
  const secondMe = await (await f.call('/auth/me', { token: clerk.token })).json();
  assert.equal(secondMe.permissions.includes('reports.gstr'), false);
});

test('owner locks a financial year and posted ledger evidence is immutable', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token, 'Locked Books')).json();
  const companyId = entity.entity.company_id;

  f.sqlite.prepare(
    `INSERT INTO vouchers (type, ref, narration, date, company_id)
     VALUES ('journal', 'immutable-1', 'Immutable test', '2025-04-02', ?)`
  ).run(companyId);
  const voucherId = f.sqlite.prepare('SELECT id FROM vouchers WHERE ref = ?').get('immutable-1').id;
  f.sqlite.prepare(
    `INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise)
     VALUES (?, '1000', 100, 0)`
  ).run(voucherId);

  assert.throws(
    () => f.sqlite.prepare('UPDATE vouchers SET narration = ? WHERE id = ?').run('changed', voucherId),
    /posted vouchers are immutable/,
  );
  assert.throws(
    () => f.sqlite.prepare('DELETE FROM vouchers WHERE id = ?').run(voucherId),
    /posted vouchers are immutable/,
  );
  const lineId = f.sqlite.prepare('SELECT id FROM voucher_lines WHERE voucher_id = ?').get(voucherId).id;
  assert.throws(
    () => f.sqlite.prepare('UPDATE voucher_lines SET debit_paise = 200 WHERE id = ?').run(lineId),
    /posted voucher lines are immutable/,
  );
  assert.throws(
    () => f.sqlite.prepare('DELETE FROM voucher_lines WHERE id = ?').run(lineId),
    /posted voucher lines are immutable/,
  );

  const lock = await f.call('/financial-year-locks', {
    method: 'POST', token: owner.token,
    body: { fy: '26-27', reason: 'year-end close' },
  });
  const lockBody = await lock.json();
  assert.equal(lock.status, 201, JSON.stringify(lockBody));
  assert.equal(lockBody.lock.company_id, companyId);
  assert.equal(lockBody.lock.period_start, '2026-04-01');
  assert.equal(lockBody.lock.period_end, '2027-04-01');

  const locks = await (await f.call('/financial-year-locks', { token: owner.token })).json();
  assert.equal(locks.locks.length, 1);
  assert.equal(locks.locks[0].fy, '26-27');
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_audit_events
      WHERE company_id = ? AND action = 'financial_year.locked'`,
  ).get(companyId).n, 1);

  assert.throws(
    () => f.sqlite.prepare(
      `INSERT INTO vouchers (type, ref, narration, date, company_id)
       VALUES ('journal', 'locked-1', 'Locked test', '2026-10-17', ?)`
    ).run(companyId),
    /financial year is locked/,
  );
  const auditId = f.sqlite.prepare(
    `SELECT id FROM auth_audit_events
      WHERE company_id = ? AND action = 'financial_year.locked'`,
  ).get(companyId).id;
  assert.throws(
    () => f.sqlite.prepare('UPDATE auth_audit_events SET action = ? WHERE id = ?').run('changed', auditId),
    /authentication audit events are immutable/,
  );
  assert.throws(
    () => f.sqlite.prepare('DELETE FROM auth_audit_events WHERE id = ?').run(auditId),
    /authentication audit events are immutable/,
  );
});

test('only an entity owner or admin may lock a financial year', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token, 'Lock Access')).json();
  await addUser(f, owner.token, { username: 'clerk', password: 'register11', role: 'sales' });
  const clerk = await (await login(f, { username: 'clerk', password: 'register11' })).json();
  await selectEntity(f, clerk.token, entity.entity.id);

  const denied = await f.call('/financial-year-locks', {
    method: 'POST', token: clerk.token, body: { fy: '26-27' },
  });
  assert.equal(denied.status, 403, await denied.text());
});

test('entity user updates roll back when their audit event cannot be written', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token, 'Atomic Access')).json();
  await addUser(f, owner.token, { username: 'clerk', password: 'register11', role: 'sales' });
  f.sqlite.exec(`
    CREATE TRIGGER fail_entity_user_audit
    BEFORE INSERT ON auth_audit_events
    WHEN NEW.action = 'entity.user.updated'
    BEGIN SELECT RAISE(ABORT, 'forced entity audit failure'); END;
  `);

  const response = await f.call('/auth/users/2', {
    method: 'PATCH', token: owner.token,
    body: { display_name: 'Should Roll Back' },
  });
  assert.equal(response.status, 500);
  const stored = f.sqlite.prepare('SELECT display_name FROM auth_users WHERE id = 2').get();
  assert.equal(stored.display_name, '');
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_audit_events
      WHERE company_id = ? AND action = 'entity.user.updated'`,
  ).get(entity.entity.company_id).n, 0);
});

test('legacy user updates roll back when their audit event cannot be written', async t => {
  const f = fixture(t, '__unassigned__');
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  f.sqlite.prepare(
    `INSERT INTO auth_users (company_id, username, password_hash, role)
      VALUES ('__unassigned__', 'clerk', 'test-hash', 'sales')`,
  ).run();
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  f.sqlite.prepare(
    `INSERT INTO auth_user_permission_overrides
      (user_id, permission_code, effect, created_by)
      VALUES (1, 'users.manage', 'grant', 1)`,
  ).run();
  f.sqlite.exec(`
    CREATE TRIGGER fail_legacy_user_audit
    BEFORE INSERT ON auth_audit_events
    WHEN NEW.action = 'user.updated'
    BEGIN SELECT RAISE(ABORT, 'forced legacy user audit failure'); END;
  `);

  const response = await f.call('/auth/users/2', {
    method: 'PATCH', token: owner.token,
    body: { display_name: 'Should Roll Back' },
  });
  assert.equal(response.status, 500);
  assert.equal(f.sqlite.prepare(
    'SELECT display_name FROM auth_users WHERE id = 2',
  ).get().display_name, '');
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_audit_events
      WHERE company_id = '__unassigned__' AND action = 'user.updated'`,
  ).get().n, 0);
});

test('session revocation rolls back when its audit event cannot be written', async t => {
  const f = fixture(t);
  await register(f, { username: 'founder', password: 'hunter2hunter' });
  const owner = await (await login(f, { username: 'founder', password: 'hunter2hunter' })).json();
  const entity = await (await createEntity(f, owner.token, 'Atomic Sessions')).json();
  await addUser(f, owner.token, { username: 'clerk', password: 'register11', role: 'sales' });
  const clerk = await (await login(f, { username: 'clerk', password: 'register11' })).json();
  await selectEntity(f, owner.token, entity.entity.id);
  await selectEntity(f, clerk.token, entity.entity.id);
  f.sqlite.exec(`
    CREATE TRIGGER fail_session_revoke_audit
    BEFORE INSERT ON auth_audit_events
    WHEN NEW.action = 'user.sessions.revoked'
    BEGIN SELECT RAISE(ABORT, 'forced session audit failure'); END;
  `);

  const response = await f.call('/auth/users/2/revoke-sessions', {
    method: 'POST', token: owner.token,
  });
  assert.equal(response.status, 500);
  assert.equal((await f.call('/auth/me', { token: clerk.token })).status, 200);
  assert.equal(f.sqlite.prepare(
    `SELECT COUNT(*) AS n FROM auth_audit_events
      WHERE company_id = ? AND action = 'user.sessions.revoked'`,
  ).get(entity.entity.company_id).n, 0);
});
