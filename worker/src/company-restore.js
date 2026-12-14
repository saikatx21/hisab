import { encryptField, isEncryptedField } from './crypto.js';
import { buildCompanyExport, companyExportTables } from './company-export.js';

const IDENTIFIER = /^[a-z][a-z0-9_]*$/;
const READ_ONLY_DATASETS = new Set(['accounts', 'companies']);
const FIELD_CONTEXT = {
  'parties.gstin': row => ['gstin', row.code],
  'bank_accounts.account_number': row => ['account_number', row.id],
  'settings.value': row => ['value', row.key],
};
const COMPANY_RELATIONS = [
  ['purchase_lines', 'product_id', 'products', 'id'],
  ['purchase_lines', 'purchase_id', 'purchases', 'id'],
  ['purchase_debit_notes', 'purchase_id', 'purchases', 'id'],
  ['purchase_debit_note_lines', 'note_ref', 'purchase_debit_notes', 'client_ref'],
  ['purchase_return_allocations', 'debit_note_line_id', 'purchase_debit_note_lines', 'id'],
  ['sale_lines', 'sale_ref', 'sales', 'client_ref'],
  ['sale_lines', 'product_id', 'products', 'id'],
  ['sale_payments', 'sale_ref', 'sales', 'client_ref'],
  ['cogs_allocations', 'sale_line_id', 'sale_lines', 'id'],
  ['cogs_allocations', 'lot_id', 'stock_lots', 'id'],
  ['credit_notes', 'sale_ref', 'sales', 'client_ref'],
  ['credit_note_lines', 'note_ref', 'credit_notes', 'client_ref'],
  ['credit_note_lines', 'sale_line_id', 'sale_lines', 'id'],
  ['return_allocations', 'credit_note_line_id', 'credit_note_lines', 'id'],
  ['return_allocations', 'cogs_allocation_id', 'cogs_allocations', 'id'],
  ['voucher_lines', 'voucher_id', 'vouchers', 'id'],
  ['service_invoice_lines', 'invoice_ref', 'service_invoices', 'client_ref'],
  ['tds_reconciliation_event_lines', 'event_ref', 'tds_reconciliation_events', 'reconciliation_ref'],
  ['e_invoice_attempts', 'document_id', 'e_invoice_documents', 'id'],
  ['e_invoice_events', 'document_id', 'e_invoice_documents', 'id'],
  ['business_orders', 'party_id', 'parties', 'id'],
  ['business_order_lines', 'order_id', 'business_orders', 'id'],
  ['business_order_lines', 'product_id', 'products', 'id'],
  ['business_order_events', 'order_id', 'business_orders', 'id'],
  ['party_transaction_allocations', 'client_ref', 'party_transactions', 'client_ref'],
];

const stable = value => {
  if (Array.isArray(value)) return value.map(stable);
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.keys(value).sort().map(key => [key, stable(value[key])]));
  }
  return value;
};
const rowKey = row => JSON.stringify(stable(row));
const identityKey = row => {
  for (const column of ['id', 'key', 'code', 'client_ref', 'reconciliation_ref']) {
    if (row[column] !== undefined && row[column] !== null) {
      return `${column}:${JSON.stringify(row[column])}`;
    }
  }
  return null;
};

/** Validate and atomically append rows from a same-company JSON snapshot. */
export async function restoreCompanyBackup(db, env, companyId, backup, actor = 'admin') {
  if (!backup || typeof backup !== 'object' || Array.isArray(backup) ||
      backup.format !== 'hisab-company-backup' || backup.schema_version !== 1 ||
      String(backup.company_id) !== String(companyId) ||
      !backup.datasets || typeof backup.datasets !== 'object' || Array.isArray(backup.datasets)) {
    return { status: 400, body: { error: 'Invalid backup or company does not match' } };
  }
  const expected = [...companyExportTables, 'accounts', 'companies'].sort();
  const legacyExpected = expected.filter(table => table !== 'party_transaction_allocations');
  const datasets = { ...backup.datasets };
  const actual = Object.keys(datasets).sort();
  if (JSON.stringify(actual) === JSON.stringify(legacyExpected)) {
    // Pre-0082 backups have no settlement-link dataset. Older party
    // transactions receive the schema default (FIFO); preserve compatibility.
    datasets.party_transaction_allocations = [];
  } else if (JSON.stringify(actual) !== JSON.stringify(expected)) {
    return { status: 400, body: { error: 'Backup datasets do not match the supported format' } };
  }
  for (const table of companyExportTables) {
    if (!Array.isArray(datasets[table])) {
      return { status: 400, body: { error: `Invalid ${table} dataset` } };
    }
    for (const row of datasets[table]) {
      if (!row || typeof row !== 'object' || Array.isArray(row) ||
          Object.keys(row).some(column => !IDENTIFIER.test(column)) ||
          ('company_id' in row && String(row.company_id) !== String(companyId))) {
        return { status: 400, body: { error: `Invalid row in ${table}` } };
      }
    }
  }
  if (!Array.isArray(datasets.accounts) || !Array.isArray(datasets.companies) ||
      datasets.companies.length !== 1 ||
      String(datasets.companies[0]?.id) !== String(companyId)) {
    return { status: 400, body: { error: 'Backup company metadata is invalid' } };
  }

  const current = await buildCompanyExport(db, env, companyId);
  for (const [childTable, childColumn, parentTable, parentColumn] of COMPANY_RELATIONS) {
    const parents = new Set([
      ...current.datasets[parentTable], ...datasets[parentTable],
    ].map(row => String(row[parentColumn])));
    for (const row of datasets[childTable]) {
      const reference = row[childColumn];
      if (reference != null && !parents.has(String(reference))) {
        return { status: 400, body: { error: `Unmatched company reference in ${childTable}.${childColumn}` } };
      }
    }
  }
  const additions = [];
  for (const table of [...companyExportTables, 'accounts', 'companies']) {
    const saved = datasets[table];
    const existing = current.datasets[table];
    if (READ_ONLY_DATASETS.has(table)) {
      if (JSON.stringify([...saved].map(rowKey).sort()) !== JSON.stringify([...existing].map(rowKey).sort())) {
        return { status: 409, body: { error: 'Company or chart of accounts differs from this backup' } };
      }
      continue;
    }
    const currentByIdentity = new Map();
    for (const row of existing) {
      const identity = identityKey(row);
      if (identity) currentByIdentity.set(identity, row);
    }
    const savedIdentities = new Set();
    const additionsForTable = [];
    for (const savedRow of saved) {
      const identity = identityKey(savedRow);
      if (identity && savedIdentities.has(identity)) {
        return { status: 400, body: { error: `Duplicate row identity in ${table}` } };
      }
      if (identity) savedIdentities.add(identity);
      const currentRow = identity ? currentByIdentity.get(identity) : null;
      if (currentRow) {
        if (rowKey(currentRow) !== rowKey(savedRow)) {
          return { status: 409, body: { error: `Current ${table} row conflicts with backup; nothing was restored` } };
        }
        continue;
      }
      additionsForTable.push(savedRow);
    }
    for (const savedRow of additionsForTable) {
      const row = JSON.parse(rowKey(savedRow));
      for (const [qualified, context] of Object.entries(FIELD_CONTEXT)) {
        const [targetTable, column] = qualified.split('.');
        if (targetTable === table && row[column] != null && row[column] !== '') {
          if (isEncryptedField(row[column])) {
            return { status: 400, body: { error: `Encrypted backup value is invalid in ${table}.${column}` } };
          }
          const [field, recordId] = context(row);
          row[column] = await encryptField(row[column], env, {
            companyId: String(companyId), table, field, recordId: String(recordId),
          });
        }
      }
      additions.push({ table, row, count: 1 });
    }
  }

  const statements = [];
  for (const { table, row, count } of additions) {
    const columns = Object.keys(row).sort();
    if (!columns.length || columns.some(column => !IDENTIFIER.test(column))) {
      return { status: 400, body: { error: `Invalid columns in ${table}` } };
    }
    for (let i = 0; i < count; i += 1) {
      statements.push(db.prepare(
        `INSERT INTO ${table} (${columns.join(', ')}) VALUES (${columns.map(() => '?').join(', ')})`,
      ).bind(...columns.map(column => row[column])));
    }
  }
  const restoredRows = additions.reduce((sum, item) => sum + item.count, 0);
  statements.push(db.prepare(`
    INSERT INTO company_restore_events (id, company_id, actor, source_exported_at, restored_rows)
    VALUES (?, ?, ?, ?, ?)
  `).bind(crypto.randomUUID(), String(companyId), actor, backup.exported_at ?? null, restoredRows));
  await db.batch(statements);
  return { status: 200, body: { restored_rows: restoredRows } };
}
