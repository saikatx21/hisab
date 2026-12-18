import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const ADMIN = 'admin-token-opening-vouchers';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql', '0004_refunds.sql', '0005_actor_identity.sql',
  '0007_sale_payments.sql', '0008_supplier_returns.sql', '0019_parties.sql',
  '0026_core_financial_company_scope.sql', '0039_new_ledger_accounts.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  t.after(() => sqlite.close());

  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { return sqlite.prepare(sql).get(...params) ?? null; },
      async run() { return sqlite.prepare(sql).run(...params); },
    };
  }
  const env = {
    COMPANY_ID: 'company-a',
    POS_ADMIN_TOKEN: ADMIN,
    POS_TOKEN: 'till-token',
    DB: { prepare: sql => statement(sql) },
  };
  const call = (path, token = ADMIN) => worker.fetch(new Request(`https://worker.test${path}`, {
    headers: { Authorization: `Bearer ${token}` },
  }), env);
  function insertVoucher(companyId, type, ref, narration, date, lines) {
    const result = sqlite.prepare(
      'INSERT INTO vouchers (type, ref, narration, date, company_id) VALUES (?, ?, ?, ?, ?)',
    ).run(type, ref, narration, date, companyId);
    const voucherId = Number(result.lastInsertRowid);
    const insertLine = sqlite.prepare(
      'INSERT INTO voucher_lines (voucher_id, account_code, debit_paise, credit_paise, company_id) VALUES (?, ?, ?, ?, ?)',
    );
    for (const line of lines) insertLine.run(voucherId, ...line, companyId);
    return voucherId;
  }
  return { sqlite, call, insertVoucher };
}

test('offline opening voucher snapshot returns only balanced opening entries for the active company', async t => {
  const f = fixture(t);
  const partyId = f.insertVoucher('company-a', 'party_opening_balance', 'OB-C001', 'Opening balance customer C001', '2026-04-01', [
    ['1100', 5000, 0], ['3200', 0, 5000],
  ]);
  const stockId = f.insertVoucher('company-a', 'journal', 'opening:item-a:1', 'Opening stock item-a', '1970-01-02', [
    ['1200', 8000, 0], ['3100', 0, 8000],
  ]);
  f.insertVoucher('company-a', 'journal', 'J-1', 'Ordinary journal', '2026-04-02', [
    ['1000', 100, 0], ['4000', 0, 100],
  ]);
  f.insertVoucher('company-b', 'party_opening_balance', 'OB-C002', 'Other company opening', '2026-04-01', [
    ['1100', 9000, 0], ['3200', 0, 9000],
  ]);

  const response = await f.call('/offline/opening-vouchers');
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), {
    company_id: 'company-a',
    vouchers: [
      {
        id: partyId, type: 'party_opening_balance', ref: 'OB-C001',
        narration: 'Opening balance customer C001', date: '2026-04-01',
        lines: [
          { account_code: '1100', debit_paise: 5000, credit_paise: 0 },
          { account_code: '3200', debit_paise: 0, credit_paise: 5000 },
        ],
      },
      {
        id: stockId, type: 'journal', ref: 'opening:item-a:1',
        narration: 'Opening stock item-a', date: '1970-01-02',
        lines: [
          { account_code: '1200', debit_paise: 8000, credit_paise: 0 },
          { account_code: '3100', debit_paise: 0, credit_paise: 8000 },
        ],
      },
    ],
    page_size: 250,
    next_after_id: null,
  });
});

test('offline opening voucher snapshot is admin-only and validates its cursor', async t => {
  const f = fixture(t);
  const unauthorized = await f.call('/offline/opening-vouchers', 'till-token');
  assert.equal(unauthorized.status, 401);

  const invalid = await f.call('/offline/opening-vouchers?after_id=-1');
  assert.equal(invalid.status, 400);
  assert.equal((await invalid.json()).error, 'after_id must be a non-negative integer');
});

test('offline opening voucher snapshot pages by voucher id without splitting voucher lines', async t => {
  const f = fixture(t);
  for (let index = 0; index < 251; index += 1) {
    f.insertVoucher('company-a', 'party_opening_balance', `OB-C${index}`, 'Opening balance', '2026-04-01', [
      ['1100', 1, 0], ['3200', 0, 1],
    ]);
  }

  const firstResponse = await f.call('/offline/opening-vouchers');
  assert.equal(firstResponse.status, 200);
  const first = await firstResponse.json();
  assert.equal(first.vouchers.length, 250);
  assert.equal(first.vouchers.every(voucher => voucher.lines.length === 2), true);
  assert.equal(first.next_after_id, first.vouchers.at(-1).id);

  const secondResponse = await f.call(`/offline/opening-vouchers?after_id=${first.next_after_id}`);
  assert.equal(secondResponse.status, 200);
  const second = await secondResponse.json();
  assert.equal(second.vouchers.length, 1);
  assert.equal(second.vouchers[0].id > first.next_after_id, true);
  assert.equal(second.next_after_id, null);
});
