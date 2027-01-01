import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 36 to 37 persists immutable source-linked supplier debit notes', () => {
  const start = source.indexOf('val MIGRATION_36_37');
  const end = source.indexOf('val MIGRATION_37_38', start);
  assert.ok(start >= 0 && end > start);
  assert.match(source, /LocalPurchaseDebitNoteEntity::class, LocalPurchaseDebitNoteLineEntity::class[\s\S]*version = 42/);
  assert.match(source, /MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const statements = [...source.slice(start, end).matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.ok(statements.length >= 11);
  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    db.exec(`CREATE TABLE local_purchase_invoices (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, remote_purchase_id INTEGER, state TEXT NOT NULL,
      PRIMARY KEY(scope, client_ref)
    )`);
    db.exec(`CREATE TABLE local_purchase_grn_matches (
      scope TEXT NOT NULL, purchase_client_ref TEXT NOT NULL, line_number INTEGER NOT NULL,
      remote_purchase_line_id INTEGER NOT NULL, grn_client_ref TEXT NOT NULL,
      grn_line_number INTEGER NOT NULL, product_id TEXT NOT NULL,
      PRIMARY KEY(scope, purchase_client_ref, line_number),
      FOREIGN KEY(scope, purchase_client_ref) REFERENCES local_purchase_invoices(scope, client_ref)
    )`);
    for (const statement of statements) db.exec(statement);
    db.exec("INSERT INTO local_purchase_invoices VALUES ('company-a', 'invoice-1', 70, 'verified')");
    db.exec(`INSERT INTO local_purchase_grn_matches
      (scope, purchase_client_ref, line_number, remote_purchase_line_id, grn_client_ref,
       grn_line_number, product_id, invoice_taxable_paise, invoice_cgst_paise,
       invoice_sgst_paise, invoice_igst_paise)
      VALUES ('company-a', 'invoice-1', 1, 90, 'grn-1', 1, 'tea', 333, 30, 30, 0)`);
    db.prepare(`INSERT INTO local_purchase_debit_notes
      (scope, client_ref, remote_purchase_id, purchase_client_ref, business_date, reason, source_json,
       actor_user_id, created_at_millis)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`)
      .run('company-a', 'return-1', 70, 'invoice-1', '2026-12-28', 'wrong_item', '{}', 9, 1000);
    const insertLine = db.prepare(`INSERT INTO local_purchase_debit_note_lines
      (scope, client_ref, line_number, remote_debit_note_line_id, purchase_client_ref,
       purchase_match_line_number, remote_purchase_line_id, grn_client_ref, grn_line_number,
       product_id, quantity_milli, taxable_paise, cgst_paise, sgst_paise, igst_paise,
       stock_cost_paise, allocation_json)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`);
    insertLine.run('company-a', 'return-1', 1, 800, 'invoice-1', 1, 90, 'grn-1', 1, 'tea', 1000, 333, 30, 30, 0, 333, '[]');
    assert.throws(() => insertLine.run('company-a', 'return-1', 2, 801, 'invoice-1', 1, 90, 'grn-1', 1, 'other', 1000, 333, 30, 30, 0, 333, '[]'), /does not match/);
    db.prepare(`UPDATE local_purchase_debit_notes SET state = 'verified', remote_debit_note_no = 'DN/26-27/1',
      taxable_paise = 333, cgst_paise = 30, sgst_paise = 30, igst_paise = 0,
      stock_cost_paise = 333, total_paise = 393
      WHERE scope = 'company-a' AND client_ref = 'return-1'`).run();
    assert.throws(() => db.prepare(`UPDATE local_purchase_debit_notes SET state = 'pending'
      WHERE scope = 'company-a' AND client_ref = 'return-1'`).run(), /identity or terminal state is immutable/);
    assert.throws(() => db.prepare(`DELETE FROM local_purchase_debit_note_lines
      WHERE scope = 'company-a' AND client_ref = 'return-1'`).run(), /purchase debit note line is immutable/);
    assert.throws(() => db.prepare(`DELETE FROM local_purchase_debit_notes
      WHERE scope = 'company-a' AND client_ref = 'return-1'`).run(), /purchase debit note evidence is immutable/);
    db.prepare(`INSERT INTO local_purchase_invoices VALUES ('company-b', 'invoice-other', 70, 'verified')`).run();
    assert.throws(() => db.prepare(`INSERT INTO local_purchase_debit_notes
      (scope, client_ref, remote_purchase_id, purchase_client_ref, business_date, reason, source_json,
       actor_user_id, created_at_millis)
      VALUES ('company-b', 'return-cross', 70, 'invoice-1', '2026-12-28', 'wrong_item', '{}', 9, 1001)`).run(), /invoice/);
  } finally {
    db.close();
  }
});
