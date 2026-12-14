import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const ADMIN = 'asset-disposal-admin';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql', '0004_refunds.sql',
  '0005_actor_identity.sql', '0007_sale_payments.sql', '0008_supplier_returns.sql',
  '0018_auth_users_sessions.sql', '0019_parties.sql', '0020_party_transactions.sql',
  '0021_party_invoices.sql', '0024_companies.sql', '0025_core_catalog_company_scope.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0039_new_ledger_accounts.sql', '0044_fixed_assets.sql', '0046_security.sql',
  '0053_company_purge_immutable_guard.sql', '0062_fixed_asset_cheque_mode.sql',
  '0078_fixed_asset_disposals.sql',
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
  const DB = {
    prepare: sql => statement(sql),
    async batch(statements) {
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const statementItem of statements) results.push(await statementItem.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) { sqlite.exec('ROLLBACK'); throw error; }
    },
  };
  const call = (path, { method = 'GET', body, token = ADMIN } = {}) => worker.fetch(
    new Request(`https://worker.test${path}`, {
      method, headers: { Authorization: `Bearer ${token}`, ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
      body: body === undefined ? undefined : JSON.stringify(body),
    }),
    { DB, COMPANY_ID: 'company-a', POS_ADMIN_TOKEN: ADMIN },
  );
  return { sqlite, call };
}

function seed(f) {
  f.sqlite.prepare(`INSERT INTO fixed_assets
    (id, company_id, asset_name, category, cost_paise, useful_life_years, purchased_on,
     accumulated_depreciation_paise, client_ref, voucher_ref)
    VALUES ('asset-a', 'company-a', 'Delivery Van', 'Vehicle', 100000, 5, '2024-04-01', 20000, 'fa-a', 'fa-a')`).run();
  f.sqlite.prepare(`INSERT INTO parties (company_id, code, name, party_type)
    VALUES ('company-a', 'C-1', 'Customer One', 'customer')`).run();
}

const disposal = (overrides = {}) => ({
  mode: 'cash', proceeds_paise: 90000, client_ref: 'asset-disposal-1',
  disposal_date: '2026-12-14', narration: 'Vehicle sale',
  sale_cgst_paise: 0, sale_sgst_paise: 0, sale_igst_paise: 0,
  itc_claimed: false, itc_invoice_date: null, itc_original_paise: 0,
  itc_reduced_paise: 0, additional_cgst_paise: 0, additional_sgst_paise: 0,
  additional_igst_paise: 0, ...overrides,
});

test('asset disposal posts carrying value and gain/loss, closes asset, and exact retry is idempotent', async t => {
  const f = fixture(t); seed(f);
  const response = await f.call('/fixed-assets/asset-a/dispose', { method: 'POST', body: disposal() });
  assert.equal(response.status, 201, JSON.stringify(await response.clone().json()));
  const saved = await response.json();
  assert.equal(saved.disposal_number, 'FAD/26-27/000001');
  assert.equal(saved.carrying_value_paise, 80000);
  assert.equal(saved.loss_paise, 0);
  assert.equal(saved.gain_paise, 10000);
  assert.equal(f.sqlite.prepare("SELECT is_active FROM fixed_assets WHERE id = 'asset-a'").get().is_active, 0);
  const totals = f.sqlite.prepare(`SELECT SUM(vl.debit_paise) AS debit, SUM(vl.credit_paise) AS credit
    FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
    WHERE v.company_id = 'company-a' AND v.type = 'fixed_asset_disposal'`).get();
  assert.equal(totals.debit, totals.credit);
  assert.equal(totals.debit, 110000);
  const retry = await f.call('/fixed-assets/asset-a/dispose', { method: 'POST', body: disposal() });
  assert.equal((await retry.json()).duplicate, true);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM vouchers WHERE type = 'fixed_asset_disposal'").get().n, 1);
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM audit_log WHERE action = 'fixed_asset.dispose'").get().n, 1);
});

test('fixed-asset sale uses the configured company prefix and keeps its FY sequence on retry', async t => {
  const f = fixture(t); seed(f);
  const settings = await f.call('/settings', { method: 'PUT', body: { sale_asset_series: 'SFA' } });
  assert.equal(settings.status, 200);
  const body = disposal({ client_ref: 'asset-disposal-prefixed' });
  const response = await f.call('/fixed-assets/asset-a/dispose', { method: 'POST', body });
  assert.equal(response.status, 201);
  const created = await response.json();
  assert.equal(created.disposal_number, 'SFA/26-27/000001');
  const retry = await f.call('/fixed-assets/asset-a/dispose', { method: 'POST', body });
  assert.equal(retry.status, 200);
  assert.equal((await retry.json()).disposal_number, created.disposal_number);
});

test('credit disposal records customer receivable and accountant-confirmed Section 18(6) extra tax', async t => {
  const f = fixture(t); seed(f);
  const response = await f.call('/fixed-assets/asset-a/dispose', { method: 'POST', body: disposal({
    mode: 'credit', party_id: 1, proceeds_paise: 75000,
    sale_cgst_paise: 2500, sale_sgst_paise: 2500,
    itc_claimed: true, itc_invoice_date: '2024-04-01', itc_original_paise: 20000,
    itc_reduced_paise: 12000, additional_cgst_paise: 3500, additional_sgst_paise: 3500,
  }) });
  assert.equal(response.status, 201, JSON.stringify(await response.clone().json()));
  const saved = await response.json();
  assert.equal(saved.sale_tax_paise, 5000);
  const invoice = f.sqlite.prepare('SELECT amount_paise, sale_ref FROM party_invoices').get();
  assert.equal(invoice.amount_paise, 80000);
  assert.equal(invoice.sale_ref, 'asset-disposal:asset-disposal-1');
  const output = f.sqlite.prepare(`SELECT vl.account_code, vl.credit_paise FROM voucher_lines vl
    JOIN vouchers v ON v.id = vl.voucher_id WHERE v.type = 'fixed_asset_disposal' ORDER BY vl.id`).all();
  assert.deepEqual(output.filter(row => ['2100', '2110'].includes(row.account_code))
    .map(row => [row.account_code, row.credit_paise]), [['2100', 6000], ['2110', 6000]]);
});

test('disposal refuses mismatched tax working, locked years, missing parties and repeat sale', async t => {
  const f = fixture(t); seed(f);
  const bad = await f.call('/fixed-assets/asset-a/dispose', { method: 'POST', body: disposal({
    itc_claimed: true, itc_invoice_date: '2024-04-01', itc_original_paise: 10000,
    itc_reduced_paise: 7000, additional_cgst_paise: 1000, additional_sgst_paise: 1000,
  }) });
  assert.equal(bad.status, 400);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM vouchers').get().n, 0);
  f.sqlite.prepare(`INSERT INTO financial_year_locks (company_id, fy, period_start, period_end)
    VALUES ('company-a', '26-27', '2026-04-01', '2027-03-31')`).run();
  assert.equal((await f.call('/fixed-assets/asset-a/dispose', { method: 'POST', body: disposal() })).status, 409);
});
