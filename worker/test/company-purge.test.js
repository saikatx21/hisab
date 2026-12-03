import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { purgeCompanyData } from '../src/company-purge.js';

function fixture() {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec(`
    PRAGMA foreign_keys = ON;
    CREATE TABLE companies (id TEXT PRIMARY KEY);
    CREATE TABLE company_purge_permits (company_ref TEXT PRIMARY KEY);
    CREATE TABLE accounts (
      code TEXT PRIMARY KEY,
      name TEXT NOT NULL,
      type TEXT NOT NULL,
      parent_code TEXT REFERENCES accounts(code)
    );
    CREATE TABLE products (
      id TEXT PRIMARY KEY,
      company_id TEXT NOT NULL REFERENCES companies(id),
      name TEXT NOT NULL
    );
    CREATE TABLE product_images (
      id INTEGER PRIMARY KEY,
      product_id TEXT NOT NULL REFERENCES products(id),
      image_key TEXT NOT NULL
    );
    CREATE TABLE vouchers (
      id INTEGER PRIMARY KEY,
      company_id TEXT NOT NULL REFERENCES companies(id)
    );
    CREATE TABLE voucher_lines (
      id INTEGER PRIMARY KEY,
      voucher_id INTEGER NOT NULL REFERENCES vouchers(id),
      company_id TEXT NOT NULL REFERENCES companies(id)
    );
    CREATE TRIGGER vouchers_no_delete BEFORE DELETE ON vouchers
    BEGIN SELECT RAISE(ABORT, 'posted vouchers are immutable'); END;
    CREATE TRIGGER voucher_lines_no_delete BEFORE DELETE ON voucher_lines
    BEGIN SELECT RAISE(ABORT, 'posted voucher lines are immutable'); END;
    CREATE TABLE financial_year_locks (company_id TEXT NOT NULL REFERENCES companies(id));
    CREATE TRIGGER financial_year_locks_no_delete BEFORE DELETE ON financial_year_locks
    BEGIN SELECT RAISE(ABORT, 'financial year locks are immutable'); END;
    CREATE TABLE auth_audit_events (id INTEGER PRIMARY KEY, company_id TEXT NOT NULL REFERENCES companies(id));
    CREATE TRIGGER auth_audit_events_no_delete BEFORE DELETE ON auth_audit_events
    BEGIN SELECT RAISE(ABORT, 'authentication audit events are immutable'); END;
    CREATE TABLE e_invoice_documents (id INTEGER PRIMARY KEY, company_id TEXT NOT NULL REFERENCES companies(id));
    CREATE TABLE e_invoice_attempts (id INTEGER PRIMARY KEY, document_id INTEGER NOT NULL REFERENCES e_invoice_documents(id));
    CREATE TABLE e_invoice_events (id INTEGER PRIMARY KEY, document_id INTEGER NOT NULL REFERENCES e_invoice_documents(id));
    CREATE TRIGGER e_invoice_attempts_no_delete BEFORE DELETE ON e_invoice_attempts
    BEGIN SELECT RAISE(ABORT, 'e_invoice_attempts are append-only'); END;
    CREATE TRIGGER e_invoice_events_no_delete BEFORE DELETE ON e_invoice_events
    BEGIN SELECT RAISE(ABORT, 'e_invoice_events are append-only'); END;
    CREATE TABLE parties (
      id TEXT PRIMARY KEY,
      company_id TEXT NOT NULL REFERENCES companies(id),
      name TEXT NOT NULL
    );
    CREATE TABLE people (id TEXT PRIMARY KEY, email TEXT NOT NULL);
    CREATE TABLE auth_users (
      id TEXT PRIMARY KEY,
      company_id TEXT NOT NULL REFERENCES companies(id),
      person_id TEXT REFERENCES people(id)
    );
    CREATE TABLE cycle_a (
      id TEXT PRIMARY KEY,
      company_id TEXT NOT NULL REFERENCES companies(id),
      cycle_b_id TEXT NOT NULL REFERENCES cycle_b(id)
    );
    CREATE TABLE cycle_b (
      id TEXT PRIMARY KEY,
      company_id TEXT NOT NULL REFERENCES companies(id),
      cycle_a_id TEXT NOT NULL REFERENCES cycle_a(id)
    );
    CREATE TABLE composite_parent (
      company_id TEXT NOT NULL,
      parent_key TEXT NOT NULL,
      -- Parent keys can span columns, and commas/parentheses inside comments are not SQL syntax.
      PRIMARY KEY (company_id, parent_key)
    );
    CREATE TABLE composite_child (
      id TEXT PRIMARY KEY,
      tenant_ref TEXT NOT NULL,
      parent_ref TEXT NOT NULL,
      note TEXT DEFAULT 'keep, comma and )',
      FOREIGN KEY (tenant_ref, parent_ref)
        REFERENCES composite_parent(company_id, parent_key)
    );
    INSERT INTO companies VALUES ('company-a'), ('company-b');
    INSERT INTO accounts VALUES
      ('root', 'Root', 'asset', NULL), ('cash', 'Cash', 'asset', 'root');
    INSERT INTO products VALUES ('item-a', 'company-a', 'A'), ('item-b', 'company-b', 'B');
    INSERT INTO product_images VALUES (1, 'item-a', 'items/item-a'), (2, 'item-b', 'items/item-b');
    INSERT INTO vouchers VALUES (1, 'company-a'), (2, 'company-b');
    INSERT INTO voucher_lines VALUES (1, 1, 'company-a'), (2, 2, 'company-b');
    INSERT INTO financial_year_locks VALUES ('company-a'), ('company-b');
    INSERT INTO auth_audit_events VALUES (1, 'company-a'), (2, 'company-b');
    INSERT INTO e_invoice_documents VALUES (1, 'company-a'), (2, 'company-b');
    INSERT INTO e_invoice_attempts VALUES (1, 1), (2, 2);
    INSERT INTO e_invoice_events VALUES (1, 1), (2, 2);
    INSERT INTO parties VALUES ('party-a', 'company-a', 'A'), ('party-b', 'company-b', 'B');
    INSERT INTO people VALUES ('person-a', 'shared@example.test');
    INSERT INTO auth_users VALUES ('user-a', 'company-a', 'person-a');
    BEGIN;
    PRAGMA defer_foreign_keys = ON;
    INSERT INTO cycle_a VALUES ('a-cycle', 'company-a', 'b-cycle');
    INSERT INTO cycle_b VALUES ('b-cycle', 'company-a', 'a-cycle');
    INSERT INTO cycle_a VALUES ('b-cycle-a', 'company-b', 'b-cycle-b');
    INSERT INTO cycle_b VALUES ('b-cycle-b', 'company-b', 'b-cycle-a');
    INSERT INTO composite_parent VALUES ('company-a', 'parent-a'), ('company-b', 'parent-b');
    INSERT INTO composite_child (id, tenant_ref, parent_ref) VALUES
      ('child-a', 'company-a', 'parent-a'), ('child-b', 'company-b', 'parent-b');
    COMMIT;
  `);
  sqlite.exec(readFileSync(new URL('../migrations/0053_company_purge_immutable_guard.sql', import.meta.url), 'utf8'));

  let requestCount = 0;
  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { requestCount += 1; return { results: sqlite.prepare(sql).all(...params) }; },
      async run() {
        if (/^PRAGMA (table_info|foreign_key_list)/i.test(sql.trim())) {
          throw new Error('D1_ERROR: not authorized: SQLITE_AUTH');
        }
        return sqlite.prepare(sql).run(...params);
      },
    };
  }
  const db = {
    prepare: sql => statement(sql),
    get requestCount() { return requestCount; },
    async batch(statements) {
      requestCount += 1;
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const entry of statements) results.push(await entry.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) {
        sqlite.exec('ROLLBACK');
        throw error;
      }
    },
  };
  return { sqlite, db };
}

test('purges one company and dependent rows while preserving other tenants and shared people', async t => {
  const { sqlite, db } = fixture();
  t.after(() => sqlite.close());

  await purgeCompanyData(db, 'company-a');

  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM companies WHERE id = ?').get('company-a').n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM products WHERE company_id = ?').get('company-a').n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM accounts').get().n, 2);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM product_images WHERE product_id = ?').get('item-a').n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers WHERE company_id = ?').get('company-a').n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM voucher_lines WHERE company_id = ?').get('company-a').n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM financial_year_locks WHERE company_id = ?').get('company-a').n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM auth_audit_events WHERE company_id = ?').get('company-a').n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM e_invoice_attempts WHERE id = 1').get().n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM e_invoice_events WHERE id = 1').get().n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM company_purge_permits').get().n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM parties WHERE company_id = ?').get('company-a').n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM auth_users WHERE company_id = ?').get('company-a').n, 0);

  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM companies WHERE id = ?').get('company-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM products WHERE company_id = ?').get('company-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM cycle_a WHERE company_id = ?').get('company-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM cycle_b WHERE company_id = ?').get('company-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM product_images WHERE product_id = ?').get('item-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers WHERE company_id = ?').get('company-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM voucher_lines WHERE company_id = ?').get('company-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM financial_year_locks WHERE company_id = ?').get('company-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM auth_audit_events WHERE company_id = ?').get('company-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM e_invoice_attempts WHERE id = 2').get().n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM e_invoice_events WHERE id = 2').get().n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM composite_child WHERE id = ?').get('child-a').n, 0);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM composite_child WHERE id = ?').get('child-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM parties WHERE company_id = ?').get('company-b').n, 1);
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM people WHERE id = ?').get('person-a').n, 1);
  assert.equal(db.requestCount, 2, 'purge should use one catalog query and one atomic delete batch');
});

test('posted voucher and line deletes remain blocked without a company purge permit', t => {
  const { sqlite } = fixture();
  t.after(() => sqlite.close());

  assert.throws(() => sqlite.prepare('DELETE FROM voucher_lines WHERE id = 1').run(), /posted voucher lines are immutable/);
  assert.throws(() => sqlite.prepare('DELETE FROM vouchers WHERE id = 1').run(), /posted vouchers are immutable/);
  assert.throws(() => sqlite.prepare('DELETE FROM financial_year_locks WHERE company_id = ?').run('company-a'), /financial year locks are immutable/);
  assert.throws(() => sqlite.prepare('DELETE FROM auth_audit_events WHERE id = 1').run(), /authentication audit events are immutable/);
  assert.throws(() => sqlite.prepare('DELETE FROM e_invoice_attempts WHERE id = 1').run(), /e_invoice_attempts are append-only/);
  assert.throws(() => sqlite.prepare('DELETE FROM e_invoice_events WHERE id = 1').run(), /e_invoice_events are append-only/);
});
