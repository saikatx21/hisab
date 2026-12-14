import { decryptField, isEncryptedField } from './crypto.js';
import * as XLSX from 'xlsx';

// Explicit business-data allowlist. Authentication tables, API keys, sessions,
// OTP/recovery material, audit_log and Worker secrets are never part of a
// company backup. audit_log has a legacy global schema in migration 0006, so
// including it would either leak across companies or make the export fail closed.
const COMPANY_TABLES = [
  'products', 'stock_lots', 'sales', 'sale_lines', 'sale_payments',
  'cogs_allocations', 'purchases', 'purchase_debit_notes',
  'purchase_debit_note_lines', 'purchase_return_allocations',
  'credit_notes', 'credit_note_lines', 'return_allocations', 'parties',
  'party_transactions', 'party_transfers', 'party_transfer_sequences', 'party_invoices', 'party_transaction_allocations', 'party_groups', 'party_reminder_settings',
  'manual_journal_sequences', 'manual_journal_entries',
  'delivery_challan_sequences', 'delivery_challans', 'delivery_challan_lines',
  'fixed_asset_disposal_sequences', 'fixed_asset_disposals', 'vouchers',
  'voucher_lines', 'invoice_series', 'settings', 'service_rate_cards',
  'business_orders', 'business_order_lines', 'business_order_events',
  'projects', 'timesheets', 'service_invoices', 'service_invoice_lines',
  'service_receipts', 'service_wip_entries', 'service_wip_releases',
  'service_wip_timesheets', 'service_revenue_accruals',
  'service_revenue_accrual_timesheets', 'service_invoice_contract_asset_allocations',
  'service_deferred_revenue_releases', 'locations', 'stock_adjustments',
  'stock_transfers', 'item_serials', 'bank_accounts', 'bank_transactions',
  'cheque_instruments',
  'loan_accounts', 'loan_transactions', 'expense_categories',
  'expense_transactions', 'other_income_transactions', 'fixed_assets',
  'fixed_asset_depreciations', 'vendor_tds_deductions', 'party_tcs_collections',
  'client_tds_override', 'service_gst_rate_history', 'service_tds_map',
  'tds_receipt_allocations', 'tds_reconciliation_events',
  'tds_reconciliation_event_lines', 'financial_year_locks', 'e_invoice_documents',
  'e_invoice_attempts', 'e_invoice_events',
];

const CONTEXT = (companyId, table, field, recordId) => ({
  companyId: String(companyId), table, field, recordId: String(recordId),
});

function companyQuery(db, table, companyId) {
  if (table === 'purchase_lines') {
    return db.prepare(`
      SELECT pl.* FROM purchase_lines pl
      JOIN purchases p ON p.id = pl.purchase_id
      WHERE p.company_id = ? ORDER BY pl.id
    `).bind(companyId);
  }
  if (table === 'purchase_debit_note_lines') {
    return db.prepare(`
      SELECT l.* FROM purchase_debit_note_lines l
      JOIN purchase_debit_notes n ON n.client_ref = l.note_ref
      WHERE n.company_id = ? ORDER BY l.id
    `).bind(companyId);
  }
  if (table === 'purchase_return_allocations') {
    return db.prepare(`
      SELECT a.* FROM purchase_return_allocations a
      JOIN purchase_debit_note_lines l ON l.id = a.debit_note_line_id
      JOIN purchase_debit_notes n ON n.client_ref = l.note_ref
      WHERE n.company_id = ? ORDER BY a.id
    `).bind(companyId);
  }
  if (table === 'service_invoice_lines') {
    return db.prepare(`
      SELECT l.* FROM service_invoice_lines l
      JOIN service_invoices i ON i.client_ref = l.invoice_ref
      WHERE i.company_id = ? ORDER BY l.id
    `).bind(companyId);
  }
  if (table === 'tds_reconciliation_event_lines') {
    return db.prepare(`
      SELECT tel.* FROM tds_reconciliation_event_lines tel
      JOIN tds_reconciliation_events e ON e.reconciliation_ref = tel.event_ref
      WHERE e.company_id = ? ORDER BY tel.event_ref, tel.allocation_id
    `).bind(companyId);
  }
  if (table === 'e_invoice_attempts') {
    return db.prepare(`
      SELECT a.* FROM e_invoice_attempts a
      JOIN e_invoice_documents d ON d.id = a.document_id
      WHERE d.company_id = ? ORDER BY a.id
    `).bind(companyId);
  }
  if (table === 'e_invoice_events') {
    return db.prepare(`
      SELECT e.* FROM e_invoice_events e
      JOIN e_invoice_documents d ON d.id = e.document_id
      WHERE d.company_id = ? ORDER BY e.id
    `).bind(companyId);
  }
  return db.prepare(`SELECT * FROM ${table} WHERE company_id = ?`).bind(companyId);
}

/** Read-only, explicitly allowlisted, transaction-snapshot for one company. */
export async function buildCompanyExport(db, env, companyId, exportedAt = new Date().toISOString()) {
  const datasets = {};
  const tables = [...COMPANY_TABLES, 'purchase_lines'];
  const statements = tables.map(table => companyQuery(db, table, companyId));
  statements.push(db.prepare('SELECT * FROM accounts ORDER BY code'));
  statements.push(db.prepare(
    'SELECT id, code, legal_name, created_at FROM companies WHERE id = ?'
  ).bind(companyId));
  // D1 batches run as one transaction, so financial rows cannot be captured
  // from different moments while new sales or vouchers are being posted.
  const results = await db.batch(statements);
  tables.forEach((table, index) => { datasets[table] = results[index].results ?? []; });
  datasets.accounts = results[statements.length - 2].results ?? [];
  datasets.companies = results[statements.length - 1].results ?? [];

  for (const party of datasets.parties) {
    if (isEncryptedField(party.gstin)) {
      party.gstin = await decryptField(
        party.gstin, env, CONTEXT(companyId, 'parties', 'gstin', party.code),
      );
    }
  }
  for (const account of datasets.bank_accounts) {
    if (isEncryptedField(account.account_number)) {
      account.account_number = await decryptField(
        account.account_number, env,
        CONTEXT(companyId, 'bank_accounts', 'account_number', account.id),
      );
    }
  }
  for (const setting of datasets.settings) {
    if (isEncryptedField(setting.value)) {
      setting.value = await decryptField(
        setting.value, env, CONTEXT(companyId, 'settings', 'value', setting.key),
      );
    }
  }

  return {
    format: 'hisab-company-backup',
    schema_version: 1,
    company_id: String(companyId),
    exported_at: exportedAt,
    datasets,
  };
}

export const companyExportTables = Object.freeze([...COMPANY_TABLES, 'purchase_lines']);

/** Convert the same snapshot to legacy Excel BIFF8 without changing row values. */
export function encodeCompanyExportXls(backup) {
  const workbook = XLSX.utils.book_new();
  const metadata = [
    ['Hisab company backup'],
    ['Schema version', backup.schema_version],
    ['Company ID', backup.company_id],
    ['Exported at (UTC)', backup.exported_at],
  ];
  XLSX.utils.book_append_sheet(workbook, XLSX.utils.aoa_to_sheet(metadata), 'Backup info');

  const usedNames = new Set(['backup info']);
  for (const [datasetName, rows] of Object.entries(backup.datasets)) {
    if ((rows ?? []).length > 65_535) throw new RangeError(`XLS row limit exceeded for ${datasetName}`);
    const columns = [...new Set((rows ?? []).flatMap(row => Object.keys(row)))];
    if (columns.length > 256) throw new RangeError(`XLS column limit exceeded for ${datasetName}`);
    const values = (rows ?? []).map(row => columns.map(column => {
      const value = row[column];
      return value && typeof value === 'object' ? JSON.stringify(value) : value ?? '';
    }));
    const sheet = XLSX.utils.aoa_to_sheet([
      columns.length ? columns : ['(no rows)'],
      ...values,
    ]);
    const base = datasetName.slice(0, 31);
    let name = base;
    let suffix = 2;
    while (usedNames.has(name.toLowerCase())) {
      const marker = ` ${suffix++}`;
      name = `${base.slice(0, 31 - marker.length)}${marker}`;
    }
    usedNames.add(name.toLowerCase());
    XLSX.utils.book_append_sheet(workbook, sheet, name);
  }
  return XLSX.write(workbook, { type: 'array', bookType: 'xls' });
}
