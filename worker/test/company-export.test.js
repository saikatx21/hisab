import test from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { readFileSync } from 'node:fs';
import * as XLSX from 'xlsx';
import { decryptField, isEncryptedField } from '../src/crypto.js';
import { buildCompanyExport, companyExportTables, encodeCompanyExportXls } from '../src/company-export.js';

function sqliteCompanyDb({
  products = [], vouchers = [], parties = [], bankAccounts = [], settings = [], migrateRestoreAudit = false,
} = {}) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  sqlite.exec('CREATE TABLE companies (id TEXT PRIMARY KEY, code TEXT, legal_name TEXT, created_at TEXT)');
  sqlite.exec('CREATE TABLE accounts (code TEXT PRIMARY KEY, name TEXT)');
  sqlite.prepare('INSERT INTO companies VALUES (?, ?, ?, ?)').run('tenant-a', 'A1', 'Acme', '2026-01-01');
  sqlite.prepare('INSERT INTO accounts VALUES (?, ?)').run('1000', 'Cash');
  for (const table of companyExportTables) {
    let schema = `company_id TEXT, id TEXT, name TEXT, value TEXT, PRIMARY KEY(company_id, id)`;
    if (table === 'products') schema = 'company_id TEXT, id TEXT, name TEXT, value TEXT, PRIMARY KEY(company_id, id), UNIQUE(company_id, name)';
    if (table === 'settings') schema = 'company_id TEXT, key TEXT PRIMARY KEY, value TEXT';
    if (table === 'parties') schema = 'company_id TEXT, id TEXT, code TEXT, gstin TEXT, PRIMARY KEY(company_id, id)';
    if (table === 'bank_accounts') schema = 'company_id TEXT, id TEXT, account_number TEXT, PRIMARY KEY(company_id, id)';
    if (table === 'purchase_lines') schema = 'id TEXT PRIMARY KEY, purchase_id TEXT, description TEXT';
    if (table === 'purchase_debit_notes') schema = 'company_id TEXT, client_ref TEXT, PRIMARY KEY(company_id, client_ref)';
    if (table === 'purchase_debit_note_lines') schema = 'id TEXT PRIMARY KEY, note_ref TEXT, description TEXT';
    if (table === 'purchase_return_allocations') schema = 'id TEXT PRIMARY KEY, debit_note_line_id TEXT';
    if (table === 'service_invoices') schema = 'company_id TEXT, client_ref TEXT, PRIMARY KEY(company_id, client_ref)';
    if (table === 'service_invoice_lines') schema = 'id TEXT PRIMARY KEY, invoice_ref TEXT, description TEXT';
    if (table === 'tds_reconciliation_events') schema = 'company_id TEXT, reconciliation_ref TEXT, PRIMARY KEY(company_id, reconciliation_ref)';
    if (table === 'tds_reconciliation_event_lines') schema = 'event_ref TEXT, allocation_id TEXT, PRIMARY KEY(event_ref, allocation_id)';
    if (table === 'e_invoice_documents') schema = 'id TEXT PRIMARY KEY, company_id TEXT';
    if (table === 'e_invoice_attempts' || table === 'e_invoice_events') {
      schema = 'id TEXT PRIMARY KEY, document_id TEXT, detail TEXT';
    }
    sqlite.exec(`CREATE TABLE ${table} (${schema})`);
  }
  const insertGeneric = (table, rows) => {
    for (const row of rows) sqlite.prepare(`INSERT INTO ${table} (company_id, id, name) VALUES (?, ?, ?)`)
      .run('tenant-a', row.id, row.name);
  };
  insertGeneric('products', products);
  insertGeneric('vouchers', vouchers);
  for (const row of parties) sqlite.prepare(
    'INSERT INTO parties (company_id, id, code, gstin) VALUES (?, ?, ?, ?)',
  ).run('tenant-a', row.id, row.code, row.gstin);
  for (const row of bankAccounts) sqlite.prepare(
    'INSERT INTO bank_accounts (company_id, id, account_number) VALUES (?, ?, ?)',
  ).run('tenant-a', row.id, row.account_number);
  for (const row of settings) sqlite.prepare(
    'INSERT INTO settings (company_id, key, value) VALUES (?, ?, ?)',
  ).run('tenant-a', row.key, row.value);

  if (migrateRestoreAudit) {
    sqlite.exec(readFileSync(new URL('../migrations/0065_company_restore_events.sql', import.meta.url), 'utf8'));
  }

  const db = {
    prepare(sql) {
      let params = [];
      const statement = {
        sql,
        bind(...values) { params = values; this.params = values; return this; },
        params,
        async all() { return { results: sqlite.prepare(sql).all(...params) }; },
        async first() { return sqlite.prepare(sql).get(...params) ?? null; },
        async run() { return sqlite.prepare(sql).run(...params); },
      };
      return statement;
    },
    async batch(statements) {
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const statement of statements) {
          results.push({ results: sqlite.prepare(statement.sql).all(...(statement.params ?? [])) });
        }
        sqlite.exec('COMMIT');
        return results;
      } catch (error) {
        sqlite.exec('ROLLBACK');
        throw error;
      }
    },
    sqlite,
  };
  return db;
}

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
    'party_transaction_allocations',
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

test('company restore accepts a legacy snapshot without transaction allocations', async () => {
  const { restoreCompanyBackup } = await import('../src/company-restore.js');
  const db = fakeDb();
  const backup = await buildCompanyExport(db, {}, 'tenant-a');
  delete backup.datasets.party_transaction_allocations;
  const result = await restoreCompanyBackup(db, {}, 'tenant-a', backup);
  assert.equal(result.status, 200);
  assert.equal(result.body.restored_rows, 0);
});

test('company restore rejects child rows linked to a parent outside the company snapshot', async () => {
  const { restoreCompanyBackup } = await import('../src/company-restore.js');
  const db = fakeDb();
  const backup = await buildCompanyExport(db, {}, 'tenant-a');
  backup.datasets.purchase_lines.push({ id: 'foreign-line', purchase_id: 'foreign-purchase' });
  const result = await restoreCompanyBackup(db, {}, 'tenant-a', backup);
  assert.equal(result.status, 400);
  assert.match(result.body.error, /Unmatched company reference/);
  assert.equal(db.batchCount, 2, 'reference validation finishes before any write batch');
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

test('SQLite restore recovers backup vouchers, preserves newer vouchers, and audits atomically', async () => {
  const { restoreCompanyBackup } = await import('../src/company-restore.js');
  const source = sqliteCompanyDb({
    products: [{ id: 'item-old', name: 'Backup item' }],
    vouchers: [{ id: 'voucher-old', name: 'Posted before backup' }],
  });
  const backup = await buildCompanyExport(source, {}, 'tenant-a');
  const current = sqliteCompanyDb({
    products: [{ id: 'item-new', name: 'Added later' }],
    vouchers: [{ id: 'voucher-new', name: 'Posted after backup' }],
    migrateRestoreAudit: true,
  });

  const result = await restoreCompanyBackup(current, {}, 'tenant-a', backup, 'owner');
  assert.deepEqual(result, { status: 200, body: { restored_rows: 2 } });
  assert.deepEqual(current.sqlite.prepare('SELECT id FROM products ORDER BY id').all().map(row => row.id),
    ['item-new', 'item-old']);
  assert.deepEqual(current.sqlite.prepare('SELECT id FROM vouchers ORDER BY id').all().map(row => row.id),
    ['voucher-new', 'voucher-old']);
  assert.equal(current.sqlite.prepare('SELECT COUNT(*) AS count FROM company_restore_events').get().count, 1);
  assert.throws(() => current.sqlite.prepare('DELETE FROM company_restore_events').run(), /immutable/);
  source.sqlite.close();
  current.sqlite.close();
});

test('SQLite restore rolls back every insert when any snapshot row conflicts', async () => {
  const { restoreCompanyBackup } = await import('../src/company-restore.js');
  const source = sqliteCompanyDb({ products: [{ id: 'same-id', name: 'Backup value' }] });
  const backup = await buildCompanyExport(source, {}, 'tenant-a');
  backup.datasets.vouchers.push({ company_id: 'tenant-a', id: 'missing-voucher', name: 'Missing' });
  const current = sqliteCompanyDb({
    products: [{ id: 'same-id', name: 'Current value' }],
    migrateRestoreAudit: true,
  });
  const result = await restoreCompanyBackup(current, {}, 'tenant-a', backup, 'owner');
  assert.equal(result.status, 409);
  assert.equal(current.sqlite.prepare('SELECT COUNT(*) AS count FROM vouchers').get().count, 0);
  assert.equal(current.sqlite.prepare('SELECT COUNT(*) AS count FROM company_restore_events').get().count, 0);
  source.sqlite.close();
  current.sqlite.close();
});

test('SQLite restore re-encrypts sensitive values with the current company contexts', async () => {
  const { restoreCompanyBackup } = await import('../src/company-restore.js');
  const env = { FIELD_ENCRYPTION_KEY: Buffer.from('0'.repeat(32)).toString('base64') };
  const source = sqliteCompanyDb({
    parties: [{ id: 'party-1', code: 'P1', gstin: '27AAAAA0000A1Z5' }],
    bankAccounts: [{ id: 'bank-1', account_number: '001234567890' }],
    settings: [{ key: 'business_signature_png', value: 'signature-data' }],
  });
  const backup = await buildCompanyExport(source, env, 'tenant-a');
  const current = sqliteCompanyDb({ migrateRestoreAudit: true });
  const result = await restoreCompanyBackup(current, env, 'tenant-a', backup, 'owner');
  assert.deepEqual(result, { status: 200, body: { restored_rows: 3 } });
  const storedParty = current.sqlite.prepare('SELECT gstin FROM parties WHERE id = ?').get('party-1').gstin;
  const storedBank = current.sqlite.prepare('SELECT account_number FROM bank_accounts WHERE id = ?').get('bank-1').account_number;
  const storedSetting = current.sqlite.prepare('SELECT value FROM settings WHERE key = ?').get('business_signature_png').value;
  assert.ok(isEncryptedField(storedParty));
  assert.ok(isEncryptedField(storedBank));
  assert.ok(isEncryptedField(storedSetting));
  const restored = await buildCompanyExport(current, env, 'tenant-a');
  assert.equal(restored.datasets.parties[0].gstin, '27AAAAA0000A1Z5');
  assert.equal(restored.datasets.bank_accounts[0].account_number, '001234567890');
  assert.equal(restored.datasets.settings[0].value, 'signature-data');
  await assert.rejects(() => decryptField(storedParty, env, {
    companyId: 'tenant-b', table: 'parties', field: 'gstin', recordId: 'P1',
  }));
  source.sqlite.close();
  current.sqlite.close();
});

test('SQLite D1 batch rolls back earlier restore inserts and audit on a database constraint error', async () => {
  const { restoreCompanyBackup } = await import('../src/company-restore.js');
  const source = sqliteCompanyDb({ products: [
    { id: 'item-a', name: 'Repeated name' },
    { id: 'item-b', name: 'Different name' },
  ] });
  const backup = await buildCompanyExport(source, {}, 'tenant-a');
  backup.datasets.products[0].name = 'Repeated name';
  assert.equal(backup.datasets.products.length, 2);
  assert.deepEqual(backup.datasets.products.map(row => row.name), ['Repeated name', 'Repeated name']);
  const current = sqliteCompanyDb({ migrateRestoreAudit: true });
  await assert.rejects(() => restoreCompanyBackup(current, {}, 'tenant-a', backup), /UNIQUE constraint failed/);
  assert.equal(current.sqlite.prepare('SELECT COUNT(*) AS count FROM products').get().count, 0);
  assert.equal(current.sqlite.prepare('SELECT COUNT(*) AS count FROM company_restore_events').get().count, 0);
  source.sqlite.close();
  current.sqlite.close();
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
