import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const source = readFileSync(fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url)), 'utf8');

test('Room 33 to 34 stores immutable local purchase invoices and GRN variance matches', () => {
  const start = source.indexOf('val MIGRATION_33_34');
  const end = source.indexOf('val MIGRATION_34_35', start);
  assert.ok(start >= 0 && end > start, 'Room 33→34 migration must be registered before the database declaration');
  assert.match(source, /LocalPurchaseInvoiceEntity::class, LocalPurchaseGrnMatchEntity::class[\s\S]*version = 42/);
  assert.match(source, /MIGRATION_32_33, MIGRATION_33_34, MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42/);
  const statements = [...source.slice(start, end).matchAll(/db\.execSQL\(\s*(?:"([^"]+)"|"""([\s\S]*?)""")\s*\)/g)]
    .map(match => match[1] ?? match[2]);
  assert.ok(statements.length >= 8, 'migration should create indexed immutable invoice and GRN match storage');
  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    db.exec(`CREATE TABLE local_grns (
      scope TEXT NOT NULL, client_ref TEXT NOT NULL, PRIMARY KEY(scope, client_ref)
    )`);
    db.exec(`CREATE TABLE local_fifo_lots (
      scope TEXT NOT NULL, lot_id INTEGER NOT NULL, product_id TEXT NOT NULL, PRIMARY KEY(scope, lot_id)
    )`);
    db.exec(`CREATE TABLE local_grn_lines (
      scope TEXT NOT NULL, grn_client_ref TEXT NOT NULL, line_number INTEGER NOT NULL,
      lot_id INTEGER NOT NULL, product_id TEXT NOT NULL,
      PRIMARY KEY(scope, grn_client_ref, line_number),
      FOREIGN KEY(scope, grn_client_ref) REFERENCES local_grns(scope, client_ref),
      FOREIGN KEY(scope, lot_id) REFERENCES local_fifo_lots(scope, lot_id)
    )`);
    db.exec("INSERT INTO local_grns VALUES ('company-a', 'grn-1')");
    db.exec("INSERT INTO local_fifo_lots VALUES ('company-a', 10, 'tea')");
    db.exec("INSERT INTO local_grn_lines VALUES ('company-a', 'grn-1', 1, 10, 'tea')");
    for (const statement of statements) db.exec(statement);

    db.prepare(`INSERT INTO local_purchase_invoices
      (scope, client_ref, remote_purchase_id, supplier_id, business_date, supplier_invoice_no,
       taxable_paise, total_paise, source_json, actor_user_id, created_at_millis)
      VALUES (?, ?, NULL, ?, ?, ?, ?, NULL, ?, ?, ?)`)
      .run('company-a', 'invoice-1', 4, '2026-12-27', 'SUP-1', 900, '{}', 9, 1000);
    db.prepare(`INSERT INTO local_purchase_grn_matches
      (scope, purchase_client_ref, line_number, remote_purchase_line_id, grn_client_ref,
       grn_line_number, product_id, matched_quantity_milli, matched_on_hand_quantity_milli,
       provisional_cost_paise, invoice_cost_paise, inventory_variance_paise, cogs_variance_paise)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`)
      .run('company-a', 'invoice-1', 1, 90, 'grn-1', 1, 'tea', 2000, 1000, 800, 900, 50, 50);
    assert.equal(db.prepare(`SELECT SUM(inventory_variance_paise + cogs_variance_paise) AS n
      FROM local_purchase_grn_matches WHERE scope = 'company-a' AND purchase_client_ref = 'invoice-1'`).get().n, 100);
    assert.throws(() => db.prepare(`INSERT INTO local_purchase_grn_matches
      (scope, purchase_client_ref, line_number, remote_purchase_line_id, grn_client_ref,
       grn_line_number, product_id, matched_quantity_milli, matched_on_hand_quantity_milli,
       provisional_cost_paise, invoice_cost_paise, inventory_variance_paise, cogs_variance_paise)
       VALUES ('company-a', 'invoice-1', 2, 91, 'grn-1', 1, 'wrong-item', 1000, 0, 400, 500, 100, 0)`).run(), /does not match/);
    db.prepare(`UPDATE local_purchase_invoices SET state = 'verified', remote_purchase_id = 70, total_paise = 900
      WHERE scope = 'company-a' AND client_ref = 'invoice-1'`).run();
    assert.throws(() => db.prepare(`UPDATE local_purchase_invoices SET total_paise = 1
      WHERE scope = 'company-a' AND client_ref = 'invoice-1'`).run(), /state transition is invalid/);
    assert.throws(() => db.prepare(`DELETE FROM local_purchase_grn_matches
      WHERE scope = 'company-a' AND purchase_client_ref = 'invoice-1'`).run(), /immutable/);
    db.prepare(`INSERT INTO local_purchase_invoices
      (scope, client_ref, supplier_id, business_date, taxable_paise,
       source_json, actor_user_id, created_at_millis)
      VALUES ('company-b', 'invoice-foreign', 4, '2026-12-27', 1, '{}', 9, 1001)`).run();
    assert.throws(() => db.prepare(`INSERT INTO local_purchase_grn_matches
      (scope, purchase_client_ref, line_number, remote_purchase_line_id, grn_client_ref,
       grn_line_number, product_id, matched_quantity_milli, matched_on_hand_quantity_milli,
       provisional_cost_paise, invoice_cost_paise, inventory_variance_paise, cogs_variance_paise)
       VALUES ('company-b', 'invoice-foreign', 1, 91, 'grn-1', 1, 'tea', 1000, 0, 400, 500, 100, 0)`).run(), /does not match/);
  } finally {
    db.close();
  }
});
