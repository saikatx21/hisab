import test from 'node:test';
import assert from 'node:assert/strict';
import * as XLSX from 'xlsx';
import { buildCompanyExport, companyExportTables, encodeCompanyExportXls } from '../src/company-export.js';

function fakeDb({ unscoped = null, extraProduct = false } = {}) {
  const calls = [];
  return {
    calls,
    batchCount: 0,
    async batch(statements) {
      this.batchCount += 1;
      const results = [];
      for (const statement of statements) results.push(await statement.all());
      return results;
    },
    prepare(sql) {
      let binds = [];
      return {
        bind(...values) { binds = values; return this; },
        async all() {
          calls.push({ sql, binds });
          if (unscoped && sql.includes(`FROM ${unscoped} WHERE company_id = ?`)) {
            throw new Error(`no such column: ${unscoped}.company_id`);
          }
          if (sql.includes('FROM companies')) return { results: [{ id: binds[0], code: 'A1' }] };
          if (sql.includes('FROM accounts')) return { results: [{ code: '1000' }] };
          if (sql.includes('FROM products') && extraProduct) return { results: [
            { company_id: binds[0], id: 1 }, { company_id: binds[0], id: 2 },
          ] };
          if (sql.includes('FROM purchase_lines')) return { results: [{ id: 7 }] };
          return { results: [{ company_id: binds[0], id: 1 }] };
        },
      };
    },
  };
}

test('company backup scopes every business table to the server company', async () => {
  const db = fakeDb();
  const backup = await buildCompanyExport(db, {}, 'tenant-a', '2026-11-25T00:00:00.000Z');

  assert.equal(backup.format, 'hisab-company-backup');
  assert.equal(backup.schema_version, 1);
  assert.equal(backup.company_id, 'tenant-a');
  assert.equal(backup.exported_at, '2026-11-25T00:00:00.000Z');
  assert.equal(db.batchCount, 1, 'all tables are read in one transaction batch');
  assert.ok(Array.isArray(backup.datasets.products));
  assert.ok(Array.isArray(backup.datasets.parties));
  assert.ok(Array.isArray(backup.datasets.stock_lots));
  assert.ok(Array.isArray(backup.datasets.sales));
  assert.ok(Array.isArray(backup.datasets.vouchers));
  assert.ok(Array.isArray(backup.datasets.purchase_lines));
  for (const table of [
    'party_reminder_settings', 'cheque_instruments', 'financial_year_locks',
    'e_invoice_documents', 'e_invoice_attempts', 'e_invoice_events',
    'business_orders', 'business_order_lines', 'business_order_events',
  ]) {
    assert.ok(Array.isArray(backup.datasets[table]), `${table} is included in the recovery snapshot`);
  }
  assert.ok(backup.datasets.vouchers.every(row => row.company_id === 'tenant-a'));
  assert.ok(db.calls.filter(call => call.sql.includes('WHERE company_id = ?'))
    .every(call => call.binds[0] === 'tenant-a'));
  for (const [table, parent] of [
    ['purchase_debit_note_lines', 'purchase_debit_notes'],
    ['purchase_return_allocations', 'purchase_debit_notes'],
    ['service_invoice_lines', 'service_invoices'],
    ['tds_reconciliation_event_lines', 'tds_reconciliation_events'],
    ['e_invoice_attempts', 'e_invoice_documents'],
    ['e_invoice_events', 'e_invoice_documents'],
  ]) {
    const call = db.calls.find(entry => entry.sql.includes(`FROM ${table} `));
    assert.ok(call, `${table} is read`);
    assert.match(call.sql, new RegExp(`JOIN ${parent}`));
    assert.match(call.sql, /company_id = \?/);
    assert.deepEqual(call.binds, ['tenant-a']);
  }
  for (const table of ['users', 'auth_users', 'auth_sessions', 'api_keys', 'people', 'otp_challenges', 'audit_log']) {
    assert.ok(!(table in backup.datasets));
  }
});

test('company backup surfaces a schema error rather than exporting an unscoped table', async () => {
  await assert.rejects(
    () => buildCompanyExport(fakeDb({ unscoped: 'products' }), {}, 'tenant-a'),
    /no such column: products.company_id/,
  );
});

test('backup allowlist contains no authentication or credential tables', () => {
  assert.ok(companyExportTables.length > 40);
  assert.ok(companyExportTables.every(table => !/^(users|auth_|api_keys|people|otp_|webauthn)/.test(table)));
});

test('HTTP company export requires an authenticated admin and marks data non-cacheable', async () => {
  const { default: worker } = await import('../src/index.js');
  const env = { DB: fakeDb(), POS_ADMIN_TOKEN: 'admin-secret' };
  const anonymous = await worker.fetch(new Request('https://worker.test/company/export'), env);
  assert.equal(anonymous.status, 401);

  const response = await worker.fetch(new Request('https://worker.test/company/export', {
    headers: { Authorization: 'Bearer admin-secret' },
  }), env);
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('cache-control'), 'no-store');
  const backup = await response.json();
  assert.equal(backup.format, 'hisab-company-backup');
  assert.equal(backup.company_id, 'default');
});

test('HTTP company restore requires an authenticated admin and validates the snapshot boundary', async () => {
  const { default: worker } = await import('../src/index.js');
  const env = { DB: fakeDb(), POS_ADMIN_TOKEN: 'admin-secret' };
  const anonymous = await worker.fetch(new Request('https://worker.test/company/restore', {
    method: 'POST', body: '{}',
  }), env);
  assert.equal(anonymous.status, 401);

  const wrongCompany = await worker.fetch(new Request('https://worker.test/company/restore', {
    method: 'POST', headers: { Authorization: 'Bearer admin-secret', 'Content-Type': 'application/json' },
    body: JSON.stringify({ format: 'hisab-company-backup', schema_version: 1, company_id: 'other', datasets: {} }),
  }), env);
  assert.equal(wrongCompany.status, 400);
  assert.match((await wrongCompany.json()).error, /Invalid backup/);
});

test('HTTP company restore rejects non-JSON input before touching company data', async () => {
  const { default: worker } = await import('../src/index.js');
  const db = fakeDb();
  const response = await worker.fetch(new Request('https://worker.test/company/restore', {
    method: 'POST', headers: { Authorization: 'Bearer admin-secret' }, body: '{invalid',
  }), { DB: db, POS_ADMIN_TOKEN: 'admin-secret' });
  assert.equal(response.status, 400);
  assert.equal(db.batchCount, 0);
});

test('company restore rejects a same-identity row conflict before writing', async () => {
  const { restoreCompanyBackup } = await import('../src/company-restore.js');
  const db = fakeDb();
  const backup = await buildCompanyExport(db, {}, 'tenant-a');
  backup.datasets.products[0].name = 'different saved value';
  const result = await restoreCompanyBackup(db, {}, 'tenant-a', backup);
  assert.equal(result.status, 409);
  assert.match(result.body.error, /Current products row conflicts/);
  assert.equal(db.batchCount, 2, 'only initial and conflict-check snapshot batches ran');
});

test('company restore preserves newer non-conflicting current rows', async () => {
  const { restoreCompanyBackup } = await import('../src/company-restore.js');
  const backup = await buildCompanyExport(fakeDb(), {}, 'tenant-a');
  const dbWithNewRow = fakeDb({ extraProduct: true });
  const result = await restoreCompanyBackup(dbWithNewRow, {}, 'tenant-a', backup);
  assert.deepEqual(result, { status: 200, body: { restored_rows: 0 } });
  assert.equal(dbWithNewRow.batchCount, 2, 'the unchanged restore is audited without rewriting current rows');
});

test('company restore appends missing snapshot rows and records the restore in one batch', async () => {
  const { restoreCompanyBackup } = await import('../src/company-restore.js');
  const db = fakeDb();
  const backup = await buildCompanyExport(db, {}, 'tenant-a');
  backup.datasets.products.push({ id: 2, company_id: 'tenant-a', name: 'Saved item' });
  const result = await restoreCompanyBackup(db, {}, 'tenant-a', backup, 'owner');
  assert.deepEqual(result, { status: 200, body: { restored_rows: 1 } });
  assert.equal(db.batchCount, 3, 'missing rows and the audit event are committed together');
  const inserts = db.calls.filter(call => call.sql.includes('INSERT INTO'));
  assert.equal(inserts.length, 2);
  assert.ok(inserts.some(call => call.sql.includes('company_restore_events')));
});

test('company backup workbook keeps a separate worksheet for every dataset', async () => {
  const backup = await buildCompanyExport(fakeDb(), {}, 'tenant-a', '2026-11-25T00:00:00.000Z');
  const bytes = encodeCompanyExportXls(backup);
  const workbook = XLSX.read(bytes, { type: 'array' });
  assert.ok(workbook.SheetNames.includes('Backup info'));
  assert.ok(workbook.SheetNames.includes('products'));
  assert.ok(workbook.SheetNames.includes('purchase_lines'));
  const items = XLSX.utils.sheet_to_json(workbook.Sheets.products, { defval: '' });
  assert.equal(items[0].id, 1);
  assert.equal(items[0].company_id, 'tenant-a');
});

test('HTTP company export serves XLS only to an authenticated administrator', async () => {
  const { default: worker } = await import('../src/index.js');
  const env = { DB: fakeDb(), POS_ADMIN_TOKEN: 'admin-secret' };
  const response = await worker.fetch(new Request('https://worker.test/company/export?format=xls', {
    headers: { Authorization: 'Bearer admin-secret' },
  }), env);
  assert.equal(response.status, 200);
  assert.match(response.headers.get('content-type'), /application\/vnd\.ms-excel/);
  const workbook = XLSX.read(new Uint8Array(await response.arrayBuffer()), { type: 'array' });
  assert.ok(workbook.SheetNames.includes('parties'));
  assert.ok(workbook.SheetNames.includes('sales'));
});

test('legacy XLS export refuses to truncate datasets beyond sheet limits', () => {
  const tooManyRows = Array.from({ length: 65_536 }, () => ({ id: 1 }));
  assert.throws(
    () => encodeCompanyExportXls({ datasets: { sales: tooManyRows } }),
    /XLS row limit exceeded for sales/,
  );
  assert.throws(
    () => encodeCompanyExportXls({ datasets: { wide: [{ ...Object.fromEntries(
      Array.from({ length: 257 }, (_, index) => [`column_${index}`, index]),
    ) }] } }),
    /XLS column limit exceeded for wide/,
  );
});
