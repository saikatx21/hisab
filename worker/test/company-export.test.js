import test from 'node:test';
import assert from 'node:assert/strict';
import * as XLSX from 'xlsx';
import { buildCompanyExport, companyExportTables, encodeCompanyExportXls } from '../src/company-export.js';

function fakeDb({ unscoped = null } = {}) {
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
  assert.ok(backup.datasets.vouchers.every(row => row.company_id === 'tenant-a'));
  assert.ok(db.calls.filter(call => call.sql.includes('WHERE company_id = ?'))
    .every(call => call.binds[0] === 'tenant-a'));
  for (const [table, parent] of [
    ['purchase_debit_note_lines', 'purchase_debit_notes'],
    ['purchase_return_allocations', 'purchase_debit_notes'],
    ['service_invoice_lines', 'service_invoices'],
    ['tds_reconciliation_event_lines', 'tds_reconciliation_events'],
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
