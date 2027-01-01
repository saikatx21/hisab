import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const source = readFileSync(sourcePath, 'utf8');

test('Room 26 to 27 stores immutable company-scoped receipt allocations linked to receipts and sales', () => {
  const start = source.indexOf('val MIGRATION_26_27');
  const end = source.indexOf('val MIGRATION_27_28', start);
  assert.ok(start >= 0 && end > start, 'Room migration 26→27 must be present');
  const block = source.slice(start, end);
  assert.match(source, /@Database\([\s\S]*?version = 42/);
  assert.match(source, /MIGRATION_23_24, MIGRATION_24_25, MIGRATION_25_26, MIGRATION_26_27, MIGRATION_27_28, MIGRATION_28_29, MIGRATION_29_30, MIGRATION_30_31, MIGRATION_31_32, MIGRATION_32_33, MIGRATION_33_34, MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const statements = [...block.matchAll(/db\.execSQL\(\s*"""([\s\S]*?)"""\s*\)|db\.execSQL\(\s*"([^"]+)"\s*\)/g)]
    .map(match => (match[1] ?? match[2]).trim());
  assert.equal(statements.length, 5, 'Migration creates the allocation table, two indexes, and two immutability triggers');

  const db = new DatabaseSync(':memory:');
  try {
    db.exec(`CREATE TABLE local_customer_receipts (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, PRIMARY KEY(scope, client_ref)
    );
    CREATE TABLE local_sale_documents (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, PRIMARY KEY(scope, client_ref)
    );
    PRAGMA foreign_keys = ON;`);
    for (const statement of statements) db.exec(statement);
    const columns = db.prepare('PRAGMA table_info(local_customer_receipt_allocations)').all();
    assert.deepEqual(columns.map(row => row.name), ['scope', 'receipt_client_ref', 'document_ref', 'amount_paise']);
    assert.deepEqual(columns.filter(row => row.pk > 0).sort((a, b) => a.pk - b.pk).map(row => row.name),
      ['scope', 'receipt_client_ref', 'document_ref']);
    const foreignKeys = db.prepare('PRAGMA foreign_key_list(local_customer_receipt_allocations)').all();
    assert.equal(foreignKeys.length, 4);
    assert.ok(foreignKeys.every(row => row.on_update === 'RESTRICT' && row.on_delete === 'RESTRICT'));

    db.prepare('INSERT INTO local_customer_receipts VALUES (?, ?)').run('company-a', 'receipt-a');
    db.prepare('INSERT INTO local_sale_documents VALUES (?, ?)').run('company-a', 'sale-a');
    const insert = db.prepare('INSERT INTO local_customer_receipt_allocations VALUES (?, ?, ?, ?)');
    insert.run('company-a', 'receipt-a', 'sale-a', 500);
    assert.throws(() => insert.run('company-b', 'receipt-a', 'sale-a', 500), /FOREIGN KEY constraint/);
    assert.throws(() => db.prepare('UPDATE local_customer_receipt_allocations SET amount_paise = 400').run(),
      /posted receipt allocation is immutable/);
    assert.throws(() => db.prepare('DELETE FROM local_customer_receipt_allocations').run(),
      /posted receipt allocation is immutable/);
  } finally {
    db.close();
  }
});

test('local open-invoice query scopes party, company, and as-of allocations/credit notes', () => {
  const match = source.match(/@Query\("""(SELECT d\.client_ref AS reference,[\s\S]*?)"""\)\s*suspend fun localCustomerOpenInvoices/);
  assert.ok(match, 'Local open-invoice DAO query must be present');
  const db = new DatabaseSync(':memory:');
  try {
    db.exec(`CREATE TABLE local_sale_documents (
      scope TEXT, client_ref TEXT, business_date TEXT, document_number TEXT, total_paise INTEGER,
      payment_mode TEXT, party_id TEXT
    );
    CREATE TABLE local_customer_receipts(scope TEXT, client_ref TEXT, txn_date TEXT);
    CREATE TABLE local_customer_receipt_allocations(scope TEXT, receipt_client_ref TEXT, document_ref TEXT, amount_paise INTEGER);
    CREATE TABLE local_credit_notes(scope TEXT, original_sale_client_ref TEXT, refund_mode TEXT, business_date TEXT, total_paise INTEGER);`);
    db.prepare('INSERT INTO local_sale_documents VALUES (?, ?, ?, ?, ?, ?, ?)')
      .run('company-a', 'sale-a', '2026-12-01', 'INV-1', 10000, 'credit', '7');
    db.prepare('INSERT INTO local_sale_documents VALUES (?, ?, ?, ?, ?, ?, ?)')
      .run('company-b', 'sale-b', '2026-12-01', 'INV-1', 9000, 'credit', '7');
    db.prepare('INSERT INTO local_customer_receipts VALUES (?, ?, ?)').run('company-a', 'r-before', '2026-12-10');
    db.prepare('INSERT INTO local_customer_receipts VALUES (?, ?, ?)').run('company-a', 'r-after', '2026-12-30');
    db.prepare('INSERT INTO local_customer_receipt_allocations VALUES (?, ?, ?, ?)').run('company-a', 'r-before', 'sale-a', 4000);
    db.prepare('INSERT INTO local_customer_receipt_allocations VALUES (?, ?, ?, ?)').run('company-a', 'r-after', 'sale-a', 1000);
    db.prepare('INSERT INTO local_credit_notes VALUES (?, ?, ?, ?, ?)').run('company-a', 'sale-a', 'credit', '2026-12-15', 2000);
    db.prepare('INSERT INTO local_credit_notes VALUES (?, ?, ?, ?, ?)').run('company-a', 'sale-a', 'credit', '2026-12-30', 500);
    const parameters = [...match[1].matchAll(/:(scope|partyId|asOfDate)/g)].map(([, key]) => ({
      scope: 'company-a', partyId: '7', asOfDate: '2026-12-20',
    })[key]);
    const positionalQuery = match[1].replace(/:(scope|partyId|asOfDate)/g, '?');
    const rows = db.prepare(positionalQuery).all(...parameters);
    assert.deepEqual(rows.map(row => [row.reference, row.outstandingPaise]), [['sale-a', 4000]], JSON.stringify({ parameters, rows }));
  } finally {
    db.close();
  }
});
