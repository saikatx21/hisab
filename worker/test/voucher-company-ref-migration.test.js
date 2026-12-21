import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';

const migration = readFileSync(new URL('../migrations/0098_company_scoped_voucher_ref.sql', import.meta.url), 'utf8');

test('voucher references are unique per company and voucher type after migration', () => {
  const db = new DatabaseSync(':memory:');
  try {
    db.exec(`
      CREATE TABLE vouchers (
        id INTEGER PRIMARY KEY,
        company_id TEXT NOT NULL DEFAULT 'default',
        type TEXT NOT NULL,
        ref TEXT
      );
      CREATE UNIQUE INDEX vouchers_ref_idx ON vouchers(type, ref) WHERE ref IS NOT NULL;
    `);

    db.exec(migration);
    const indexes = db.prepare(
      "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'vouchers'"
    ).all().map(({ name }) => name);
    assert.ok(indexes.includes('vouchers_company_ref_idx'));
    assert.ok(!indexes.includes('vouchers_ref_idx'));

    const insertVoucher = db.prepare(
      'INSERT INTO vouchers(company_id, type, ref) VALUES (?, ?, ?)'
    );
    for (const type of ['party_receipt', 'journal', 'sale', 'purchase', 'expense', 'service_invoice']) {
      insertVoucher.run('company-a', type, 'same-ref');
      assert.doesNotThrow(() => insertVoucher.run('company-b', type, 'same-ref'),
        `second company should be able to reuse ${type} reference`);
      assert.throws(() => insertVoucher.run('company-a', type, 'same-ref'), /UNIQUE constraint failed/,
        `same company should not duplicate ${type} reference`);
    }
  } finally {
    db.close();
  }
});
