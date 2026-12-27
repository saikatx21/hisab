/**
 * Party receipts, payments and ledger (Phase 6 debit/credit), against 0020.
 *
 * Proves: a customer receipt posts Dr Cash/Bank / Cr Debtors and a supplier
 * payment Dr Creditors / Cr Cash/Bank (trial balance net 0); receipts/payments
 * are idempotent on client_ref and reject a reused ref for a different txn; a
 * receipt refuses a supplier and a payment a customer; the ledger reports the
 * opening balance + a running balance that each receipt/payment reduces; aging
 * buckets the outstanding; and the till token is denied.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
const migrations = [
  '0001_initial.sql',
  '0002_foundation.sql',
  '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0010_projects_timesheets.sql',
  '0011_service_posting_foundation.sql',
  '0012_service_billing_gating.sql',
  '0013_service_invoices.sql',
  '0014_service_receipts.sql',
  '0015_tds_receipts_26as.sql',
  '0016_service_wip.sql',
  '0017_service_over_time.sql',
  '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql',
  '0019_parties.sql',
  '0020_party_transactions.sql',
  '0046_security.sql',
  '0053_company_purge_immutable_guard.sql',
  '0055_party_network_invites.sql',
  '0021_party_invoices.sql',
  '0022_stock_adjustments.sql',
  '0023_party_groups.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0061_cheque_party_transaction_mode.sql',
  '0040_locations.sql', '0049_import_template_fields.sql',
  '0050_quantity_milliunits.sql', '0051_stock_adjustment_quantity_milli.sql',
  '0052_item_party_attribution.sql',
  '0064_business_orders.sql',
  '0070_purchase_idempotency.sql',
  '0071_sale_document_details.sql', '0072_sale_eway_bill_number.sql',
  '0073_sale_line_display_and_discount.sql',
  '0074_sales_document_kinds.sql', '0075_manual_journal_entries.sql',
  '0076_delivery_challans.sql', '0077_party_transfers.sql',
  '0081_party_receipt_numbering.sql',
  '0082_party_transaction_allocations.sql',
  '0083_party_settlement_discounts.sql',
  '0084_supplier_advances.sql',
  '0098_company_scoped_voucher_ref.sql',
  '0101_party_transaction_settlements.sql',
];

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const name of migrations) {
    try {
      sqlite.exec(readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));
    } catch (error) {
      error.message = `${name}: ${error.message}`;
      throw error;
    }
  }
  // Purchase response reconciliation reads the later GRN invoice-match shape
  // even for an ordinary purchase with no matched receipts. Keep these empty
  // tables in this focused pre-0102 fixture so that the no-match path is real.
  sqlite.exec(`
    CREATE TABLE goods_receipts (
      id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, client_ref TEXT NOT NULL
    );
    CREATE TABLE goods_receipt_lines (
      id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, goods_receipt_id INTEGER NOT NULL,
      line_no INTEGER NOT NULL, product_id TEXT NOT NULL
    );
    CREATE TABLE grn_invoice_matches (
      id INTEGER PRIMARY KEY, company_id TEXT NOT NULL, grn_line_id INTEGER NOT NULL,
      purchase_id INTEGER NOT NULL, purchase_line_id INTEGER NOT NULL,
      matched_quantity_milli INTEGER NOT NULL, matched_on_hand_qty_milli INTEGER NOT NULL,
      provisional_cost_paise INTEGER NOT NULL, invoice_cost_paise INTEGER NOT NULL,
      inventory_variance_paise INTEGER NOT NULL, cogs_variance_paise INTEGER NOT NULL
    );
  `);
  sqlite.exec('CREATE TABLE offline_sync_device_events (company_id TEXT NOT NULL, after_json TEXT NOT NULL)');
  sqlite.exec(readFileSync(new URL('../migrations/0094_local_primary_writer_party_payment_fence.sql', import.meta.url), 'utf8'));
  sqlite.exec(readFileSync(new URL('../migrations/0095_local_primary_writer_receipt_fence.sql', import.meta.url), 'utf8'));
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
        for (const s of statements) results.push(await s.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) { sqlite.exec('ROLLBACK'); throw error; }
    },
  };
  const env = { DB, COMPANY_ID: 'default', POS_TOKEN: TOKEN, POS_ADMIN_TOKEN: ADMIN };
  const call = (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), env);
  };
  return { sqlite, env, call };
}

test('party settlement migration preserves existing single-mode transactions as single', () => {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const name of migrations.filter(name => name !== '0101_party_transaction_settlements.sql')) {
    sqlite.exec(readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));
  }
  sqlite.prepare('INSERT INTO parties (company_id, code, name, party_type) VALUES (?, ?, ?, ?)')
    .run('default', 'MIG-CUST', 'Migration Customer', 'customer');
  sqlite.prepare(`INSERT INTO party_transactions
      (company_id, party_id, kind, mode, amount_paise, txn_date, client_ref, voucher_ref)
    VALUES ('default', 1, 'receipt', 'cash', 12500, '2026-04-10', 'MIG-RECEIPT', 'MIG-RECEIPT')`).run();

  sqlite.exec(readFileSync(new URL('../migrations/0101_party_transaction_settlements.sql', import.meta.url), 'utf8'));
  const preserved = sqlite.prepare(`
    SELECT id, mode, amount_paise, settlement_kind FROM party_transactions
    WHERE company_id = 'default' AND client_ref = 'MIG-RECEIPT'
  `).get();
  assert.equal(preserved.id, 1);
  assert.equal(preserved.mode, 'cash');
  assert.equal(preserved.amount_paise, 12500);
  assert.equal(preserved.settlement_kind, 'single');
  assert.equal(sqlite.prepare('SELECT COUNT(*) AS n FROM party_transaction_settlements').get().n, 0);
  sqlite.close();
});

const makeParty = (f, extra = {}) => f.call('/parties', {
  method: 'POST',
  body: { code: 'ACME', name: 'ACME Corp', party_type: 'customer', ...extra },
});
const partyId = (f, code = 'ACME') => f.sqlite.prepare('SELECT id FROM parties WHERE code = ?').get(code).id;
const trialNet = sqlite => {
  const r = sqlite.prepare('SELECT COALESCE(SUM(debit_paise),0) d, COALESCE(SUM(credit_paise),0) c FROM voucher_lines').get();
  return r.d - r.c;
};
const acc = (sqlite, code, col) =>
  sqlite.prepare(`SELECT COALESCE(SUM(${col}),0) v FROM voucher_lines WHERE account_code = ?`).get(code).v;

test('party list includes the latest company-scoped activity date', async t => {
  const f = fixture(t);
  await makeParty(f, { opening_balance_paise: 10000, opening_balance_dir: 'dr', opening_balance_as_on: '2025-04-01' });
  const id = partyId(f);
  f.sqlite.prepare(
    `INSERT INTO party_transactions
       (company_id, party_id, kind, mode, amount_paise, txn_date, client_ref, voucher_ref)
     VALUES ('default', ?, 'receipt', 'cash', 100, '2026-10-04', 'receipt-latest', 'receipt-latest')`
  ).run(id);
  f.sqlite.prepare(
    `INSERT INTO sales (client_ref, total, items, sold_at, company_id, party_id)
     VALUES ('sale-latest', 100, '[]', '2026-11-01T12:00:00.000Z', 'default', ?)`
  ).run(id);
  f.sqlite.prepare(
    `INSERT INTO purchases (supplier_name, invoice_date, company_id, party_id)
     VALUES ('Supplier', '2026-09-01', 'default', ?)`
  ).run(id);
  f.sqlite.prepare(
    `INSERT INTO party_transactions
       (company_id, party_id, kind, mode, amount_paise, txn_date, client_ref, voucher_ref)
     VALUES ('another-company', ?, 'receipt', 'cash', 100, '2030-01-01', 'foreign-receipt', 'foreign-receipt')`
  ).run(id);

  const parties = await (await f.call('/parties')).json();
  assert.equal(parties[0].last_transaction_date, '2026-11-01');
});

// --- posting ----------------------------------------------------------------

test('a customer cash receipt posts Dr Cash / Cr Debtors, trial balance net 0', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const res = await f.call(`/parties/${id}/receipts`, {
    method: 'POST',
    body: { mode: 'cash', amount_paise: 50000, client_ref: 'RCPT-1', txn_date: '2026-04-10' },
  });
  assert.equal(res.status, 201, await res.text());
  assert.equal(acc(f.sqlite, '1000', 'debit_paise'), 50000, 'Cash debited');
  assert.equal(acc(f.sqlite, '1100', 'credit_paise'), 50000, 'Debtors credited');
  assert.equal(trialNet(f.sqlite), 0);
  const v = f.sqlite.prepare("SELECT type, ref FROM vouchers").get();
  assert.equal(v.type, 'party_receipt');
  assert.equal(v.ref, 'RCPT-1');
});

test('a customer receipt preserves Worker-safe paise above the Android Int range', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const amountPaise = 2_147_483_648;
  const res = await f.call(`/parties/${id}/receipts`, {
    method: 'POST',
    body: { mode: 'cash', amount_paise: amountPaise, client_ref: 'RCPT-LONG-PAISE', txn_date: '2026-04-10' },
  });
  assert.equal(res.status, 201, await res.text());
  assert.equal(acc(f.sqlite, '1000', 'debit_paise'), amountPaise, 'Cash debited exactly');
  assert.equal(acc(f.sqlite, '1100', 'credit_paise'), amountPaise, 'Debtors credited exactly');
  assert.equal(trialNet(f.sqlite), 0);
});

test('a split customer receipt stores its exact settlements and posts balanced cash and bank lines', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const body = {
    amount_paise: 50000,
    client_ref: 'RCPT-SPLIT-01',
    txn_date: '2026-04-10',
    settlements: [
      { mode: 'cash', amount_paise: 20000 },
      { mode: 'bank', amount_paise: 30000 },
    ],
  };
  const res = await f.call(`/parties/${id}/receipts`, { method: 'POST', body });
  assert.equal(res.status, 201, await res.text());
  assert.equal(acc(f.sqlite, '1000', 'debit_paise'), 20000);
  assert.equal(acc(f.sqlite, '1010', 'debit_paise'), 30000);
  assert.equal(acc(f.sqlite, '1100', 'credit_paise'), 50000);
  assert.equal(trialNet(f.sqlite), 0);
  const savedTransaction = f.sqlite.prepare('SELECT mode, settlement_kind FROM party_transactions WHERE company_id = ? AND client_ref = ?')
    .get('default', body.client_ref);
  assert.equal(savedTransaction.mode, 'bank');
  assert.equal(savedTransaction.settlement_kind, 'split');
  assert.deepEqual(
    f.sqlite.prepare('SELECT mode, amount_paise FROM party_transaction_settlements WHERE company_id = ? AND client_ref = ? ORDER BY mode')
      .all('default', body.client_ref).map(row => ({ mode: row.mode, amount_paise: row.amount_paise })),
    [{ mode: 'bank', amount_paise: 30000 }, { mode: 'cash', amount_paise: 20000 }],
  );
  const ledger = await (await f.call(`/parties/${id}/ledger`)).json();
  const receipt = ledger.entries.find(entry => entry.client_ref === body.client_ref);
  assert.equal(receipt.mode, 'split');
  assert.deepEqual(receipt.settlements, [
    { mode: 'bank', amount_paise: 30000 },
    { mode: 'cash', amount_paise: 20000 },
  ]);
  const balances = await (await f.call('/reports/party-invoice-balances?from=2026-04-01&to=2026-04-30&as_of=2026-04-30')).json();
  const reported = balances.transactions.find(entry => entry.client_ref === body.client_ref);
  assert.equal(reported.mode, 'split');
  assert.deepEqual(reported.settlements, receipt.settlements);
  assert.throws(() => f.sqlite.prepare(`
    INSERT INTO party_transaction_settlements (company_id, client_ref, mode, amount_paise)
    VALUES (?, ?, 'card', 1)
  `).run('default', body.client_ref), /settlement does not match a split party transaction/);
});

test('split customer receipt retries compare saved per-mode amounts and reject a changed breakdown', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const body = {
    amount_paise: 50000,
    client_ref: 'RCPT-SPLIT-RETRY',
    txn_date: '2026-04-10',
    settlements: [
      { mode: 'cash', amount_paise: 20000 },
      { mode: 'bank', amount_paise: 30000 },
    ],
  };
  const first = await f.call(`/parties/${id}/receipts`, { method: 'POST', body });
  assert.equal(first.status, 201, await first.text());
  const reordered = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: { ...body, settlements: [...body.settlements].reverse() },
  });
  assert.equal(reordered.status, 200);
  assert.equal((await reordered.json()).duplicate, true);
  const changed = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: { ...body, settlements: [
      { mode: 'cash', amount_paise: 25000 },
      { mode: 'bank', amount_paise: 25000 },
    ] },
  });
  assert.equal(changed.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, 1);
  assert.equal(trialNet(f.sqlite), 0);
});

test('split settlement rejects duplicate modes, invalid rows and totals that do not equal received cash', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const base = { amount_paise: 50000, txn_date: '2026-04-10' };
  const cases = [
    [{ mode: 'cash', amount_paise: 20000 }, { mode: 'cash', amount_paise: 30000 }],
    [{ mode: 'cash', amount_paise: 20000 }, { mode: 'bank', amount_paise: 29999 }],
    [{ mode: 'credit', amount_paise: 20000 }, { mode: 'bank', amount_paise: 30000 }],
    [{ mode: 'cash', amount_paise: 20000 }, { mode: 'cheque', amount_paise: 30000 }],
  ];
  for (let index = 0; index < cases.length; index += 1) {
    const res = await f.call(`/parties/${id}/receipts`, {
      method: 'POST',
      body: { ...base, client_ref: `RCPT-SPLIT-BAD-${index}`, settlements: cases[index] },
    });
    assert.equal(res.status, 400, await res.text());
  }
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM party_transactions').get().n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, 0);
});

test('split supplier payment refuses TDS and does not write a transaction', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'SUPPLIER', name: 'Supplier', party_type: 'supplier' });
  const id = partyId(f, 'SUPPLIER');
  const res = await f.call(`/parties/${id}/payments`, {
    method: 'POST',
    body: {
      amount_paise: 50000,
      client_ref: 'PAY-SPLIT-TDS',
      txn_date: '2026-04-10',
      tds_section_code: '194C',
      settlements: [
        { mode: 'cash', amount_paise: 20000 },
        { mode: 'bank', amount_paise: 30000 },
      ],
    },
  });
  assert.equal(res.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM party_transactions').get().n, 0);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, 0);
});

test('a split supplier payment debits Creditors and credits each settlement account', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'SUPPLIER', name: 'Supplier', party_type: 'supplier' });
  const id = partyId(f, 'SUPPLIER');
  const res = await f.call(`/parties/${id}/payments`, {
    method: 'POST',
    body: {
      amount_paise: 50000,
      client_ref: 'PAY-SPLIT-01',
      txn_date: '2026-04-10',
      settlements: [
        { mode: 'cash', amount_paise: 20000 },
        { mode: 'bank', amount_paise: 30000 },
      ],
    },
  });
  assert.equal(res.status, 201, await res.text());
  assert.equal(acc(f.sqlite, '2000', 'debit_paise'), 50000);
  assert.equal(acc(f.sqlite, '1000', 'credit_paise'), 20000);
  assert.equal(acc(f.sqlite, '1010', 'credit_paise'), 30000);
  assert.equal(trialNet(f.sqlite), 0);
});

test('a split supplier on-account payment debits Supplier Advances when invoice linking is disabled', async t => {
  const f = fixture(t);
  const setting = await f.call('/settings', {
    method: 'PUT', body: { link_payments_to_invoices_enabled: false },
  });
  assert.equal(setting.status, 200, await setting.text());
  await makeParty(f, { code: 'SUP-ONACCOUNT-SPLIT', name: 'Supplier', party_type: 'supplier' });
  const id = partyId(f, 'SUP-ONACCOUNT-SPLIT');
  const res = await f.call(`/parties/${id}/payments`, {
    method: 'POST',
    body: {
      amount_paise: 50000,
      client_ref: 'PAY-SPLIT-ONACCOUNT-01',
      txn_date: '2026-04-10',
      allocations: [],
      settlements: [
        { mode: 'cash', amount_paise: 20000 },
        { mode: 'bank', amount_paise: 30000 },
      ],
    },
  });
  assert.equal(res.status, 201, await res.text());
  assert.equal(acc(f.sqlite, '1120', 'debit_paise'), 50000);
  assert.equal(acc(f.sqlite, '1000', 'credit_paise'), 20000);
  assert.equal(acc(f.sqlite, '1010', 'credit_paise'), 30000);
  assert.equal(trialNet(f.sqlite), 0);
});

test('payment settlement discounts require a full invoice allocation and post without changing invoice GST', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  await creditSale(f, id, { client_ref: 'SALE-DISCOUNT-01', business_date: '2026-04-01' });
  const invoice = f.sqlite.prepare('SELECT amount_paise FROM party_invoices WHERE sale_ref = ?')
    .get('SALE-DISCOUNT-01');
  const invoiceTax = f.sqlite.prepare('SELECT total_paise FROM sales WHERE client_ref = ?')
    .get('SALE-DISCOUNT-01').total_paise;
  const disabled = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: {
      mode: 'cash', amount_paise: invoice.amount_paise, discount_paise: 100,
      client_ref: 'RCPT-DISCOUNT-DISABLED', txn_date: '2026-04-02',
      allocations: [{ document_ref: 'SALE-DISCOUNT-01', amount_paise: invoice.amount_paise }],
    },
  });
  assert.equal(disabled.status, 409, await disabled.text());

  const setting = await f.call('/settings', { method: 'PUT', body: { discount_during_payment_enabled: true } });
  assert.equal(setting.status, 200, await setting.text());
  const shop = await (await f.call('/shop')).json();
  assert.equal(shop.discount_during_payment_enabled, true);

  const partial = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: {
      mode: 'cash', amount_paise: invoice.amount_paise, discount_paise: 100,
      client_ref: 'RCPT-DISCOUNT-PARTIAL', txn_date: '2026-04-02',
      allocations: [{ document_ref: 'SALE-DISCOUNT-01', amount_paise: invoice.amount_paise - 100 }],
    },
  });
  assert.equal(partial.status, 409, await partial.text());

  const receipt = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: {
      mode: 'cash', amount_paise: invoice.amount_paise, discount_paise: 100,
      client_ref: 'RCPT-DISCOUNT-FULL', txn_date: '2026-04-02',
      allocations: [{ document_ref: 'SALE-DISCOUNT-01', amount_paise: invoice.amount_paise }],
    },
  });
  assert.equal(receipt.status, 201, await receipt.text());
  assert.equal(acc(f.sqlite, '1000', 'debit_paise'), invoice.amount_paise - 100);
  assert.equal(acc(f.sqlite, '5220', 'debit_paise'), 100);
  assert.equal(acc(f.sqlite, '1100', 'credit_paise'), invoice.amount_paise);
  assert.equal(trialNet(f.sqlite), 0);
  assert.equal(f.sqlite.prepare('SELECT total_paise FROM sales WHERE client_ref = ?')
    .get('SALE-DISCOUNT-01').total_paise, invoiceTax);
  assert.equal(f.sqlite.prepare('SELECT discount_paise FROM party_transactions WHERE client_ref = ?')
    .get('RCPT-DISCOUNT-FULL').discount_paise, 100);
  const report = await (await f.call('/reports/party-invoice-balances?from=1970-01-01&to=2099-12-31&as_of=2099-12-31')).json();
  assert.equal(report.invoices.find(row => row.sale_ref === 'SALE-DISCOUNT-01').outstanding_paise, 0);
  assert.equal(report.transactions.find(row => row.client_ref === 'RCPT-DISCOUNT-FULL').discount_paise, 100);
  const statement = await (await f.call(`/parties/${id}/ledger?as_of=2099-12-31`)).json();
  const statementReceipt = statement.entries.find(row => row.client_ref === 'RCPT-DISCOUNT-FULL');
  assert.equal(statementReceipt.amount_paise, invoice.amount_paise);
  assert.equal(statementReceipt.cash_amount_paise, invoice.amount_paise - 100);
  assert.equal(statementReceipt.discount_paise, 100);

  await makeParty(f, { code: 'SUP-DISC', name: 'Supplier', party_type: 'supplier' });
  const supplierId = partyId(f, 'SUP-DISC');
  const purchaseResponse = await f.call('/purchases', {
    method: 'POST', body: {
      party_id: supplierId, supplier_name: 'Supplier', supplier_inv_no: 'DISC-SUP-1',
      payment_mode: 'credit', business_date: '2026-04-01',
      lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 10000 }],
    },
  });
  assert.equal(purchaseResponse.status, 201, await purchaseResponse.text());
  const purchase = f.sqlite.prepare('SELECT id, total_paise FROM purchases WHERE supplier_inv_no = ?')
    .get('DISC-SUP-1');
  const tdsConflict = await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST', body: {
      mode: 'bank', amount_paise: purchase.total_paise, discount_paise: 200,
      tds_section_code: '194C', client_ref: 'PAY-DISCOUNT-TDS', txn_date: '2026-04-02',
      allocations: [{ document_ref: String(purchase.id), amount_paise: purchase.total_paise }],
    },
  });
  assert.equal(tdsConflict.status, 409, await tdsConflict.text());
  const payout = await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST', body: {
      mode: 'bank', amount_paise: purchase.total_paise, discount_paise: 200,
      client_ref: 'PAY-DISCOUNT-FULL', txn_date: '2026-04-02',
      allocations: [{ document_ref: String(purchase.id), amount_paise: purchase.total_paise }],
    },
  });
  assert.equal(payout.status, 201, await payout.text());
  assert.equal(acc(f.sqlite, '2000', 'debit_paise'), purchase.total_paise);
  assert.equal(acc(f.sqlite, '1010', 'credit_paise'), purchase.total_paise - 200);
  assert.equal(acc(f.sqlite, '4220', 'credit_paise'), 200);
  assert.equal(trialNet(f.sqlite), 0);
  const paidPurchase = await (await f.call('/reports/party-invoice-balances?from=1970-01-01&to=2099-12-31&as_of=2099-12-31')).json();
  assert.equal(paidPurchase.purchases.find(row => row.purchase_id === purchase.id).outstanding_paise, 0);
  assert.equal(paidPurchase.transactions.find(row => row.client_ref === 'PAY-DISCOUNT-FULL').cash_amount_paise,
    purchase.total_paise - 200);
});

test('Link Payments to Invoices gates allocations and posts customer/vendor advances separately', async t => {
  const f = fixture(t);
  assert.equal(f.sqlite.prepare('SELECT type FROM accounts WHERE code = ?').get('1120')?.type, 'asset');
  assert.equal(f.sqlite.prepare('SELECT type FROM accounts WHERE code = ?').get('2010')?.type, 'liability');
  await makeParty(f);
  const id = partyId(f);
  await creditSale(f, id, { client_ref: 'SALE-LINK-SETTING', business_date: '2026-04-01' });
  const invoice = f.sqlite.prepare('SELECT amount_paise FROM party_invoices WHERE sale_ref = ?')
    .get('SALE-LINK-SETTING');

  assert.equal((await (await f.call('/shop')).json()).link_payments_to_invoices_enabled, true);
  const setting = await f.call('/settings', {
    method: 'PUT', body: { link_payments_to_invoices_enabled: false },
  });
  assert.equal(setting.status, 200, await setting.text());

  const blockedAllocation = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: {
      mode: 'cash', amount_paise: invoice.amount_paise,
      client_ref: 'RCPT-LINK-SETTING-BLOCKED', txn_date: '2026-04-02',
      allocations: [{ document_ref: 'SALE-LINK-SETTING', amount_paise: invoice.amount_paise }],
    },
  });
  assert.equal(blockedAllocation.status, 409, await blockedAllocation.text());

  const onAccount = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: {
      mode: 'cash', amount_paise: 2_147_483_648, client_ref: 'RCPT-LINK-SETTING-ONACCOUNT',
      txn_date: '2026-04-02', allocations: [],
    },
  });
  assert.equal(onAccount.status, 201, await onAccount.text());
  assert.equal(f.sqlite.prepare(`SELECT COUNT(*) AS n FROM party_transaction_allocations
    WHERE company_id = ? AND client_ref = ?`)
    .get('default', 'RCPT-LINK-SETTING-ONACCOUNT').n, 0);
  assert.equal(f.sqlite.prepare('SELECT allocation_mode FROM party_transactions WHERE client_ref = ?')
    .get('RCPT-LINK-SETTING-ONACCOUNT').allocation_mode, 'manual');

  const customerLines = f.sqlite.prepare(`
    SELECT vl.account_code, vl.debit_paise, vl.credit_paise
      FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
     WHERE v.company_id = ? AND v.ref = ? ORDER BY vl.id
  `).all('default', 'RCPT-LINK-SETTING-ONACCOUNT');
  assert.deepEqual(customerLines.map(row => [row.account_code, row.debit_paise, row.credit_paise]), [
    ['1000', 2_147_483_648, 0], ['2010', 0, 2_147_483_648],
  ]);

  await makeParty(f, { code: 'SUP-ONACCOUNT', name: 'Supplier', party_type: 'supplier' });
  const supplierId = partyId(f, 'SUP-ONACCOUNT');
  const purchase = await f.call('/purchases', {
    method: 'POST', body: {
      party_id: supplierId, supplier_name: 'Supplier', supplier_inv_no: 'SUP-ONACCOUNT-1',
      payment_mode: 'credit', business_date: '2026-04-01',
      lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 10000 }],
    },
  });
  assert.equal(purchase.status, 201, await purchase.text());
  const payout = await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST', body: {
      mode: 'bank', amount_paise: 2_147_483_648, client_ref: 'PAY-LINK-SETTING-ONACCOUNT',
      txn_date: '2026-04-02', allocations: [],
    },
  });
  assert.equal(payout.status, 201, await payout.text());
  const supplierLines = f.sqlite.prepare(`
    SELECT vl.account_code, vl.debit_paise, vl.credit_paise
      FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
     WHERE v.company_id = ? AND v.ref = ? ORDER BY vl.id
  `).all('default', 'PAY-LINK-SETTING-ONACCOUNT');
  assert.deepEqual(supplierLines.map(row => [row.account_code, row.debit_paise, row.credit_paise]), [
    ['1120', 2_147_483_648, 0], ['1010', 0, 2_147_483_648],
  ]);
  assert.equal(trialNet(f.sqlite), 0);
});

test('Payment-In numbers use the company prefix and FY counter and remain idempotent', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const configured = await f.call('/settings', {
    method: 'PUT', body: { payment_in_series: 'RCV' },
  });
  assert.equal(configured.status, 200, await configured.text());
  const invalid = await f.call('/settings', {
    method: 'PUT', body: { payment_in_series: 'not valid' },
  });
  assert.equal(invalid.status, 400);
  const body = { mode: 'cash', amount_paise: 500, client_ref: 'numbered-1', txn_date: '2026-04-10' };
  const first = await f.call(`/parties/${id}/receipts`, { method: 'POST', body });
  const firstJson = await first.json();
  assert.equal(first.status, 201);
  assert.equal(firstJson.payment_in_no, 'RCV/26-27/0001');
  assert.equal(f.sqlite.prepare('SELECT payment_in_no FROM party_transactions WHERE client_ref = ?').get(body.client_ref).payment_in_no,
    'RCV/26-27/0001');
  assert.equal(trialNet(f.sqlite), 0, 'adding a document number leaves the posted voucher balanced');

  const duplicate = await f.call(`/parties/${id}/receipts`, { method: 'POST', body });
  assert.equal(duplicate.status, 200);
  assert.equal((await duplicate.json()).payment_in_no, 'RCV/26-27/0001');
  assert.equal(f.sqlite.prepare('SELECT last_no FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?')
    .get('default', 'RCV', '26-27').last_no, 1, 'an exact retry does not consume another number');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM party_transactions WHERE company_id = ? AND client_ref = ?')
    .get('default', body.client_ref).n, 1, 'an exact retry does not create another receipt');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers WHERE company_id = ? AND ref = ?')
    .get('default', body.client_ref).n, 1, 'an exact retry does not create another voucher');

  const next = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: { ...body, client_ref: 'numbered-2' },
  });
  assert.equal(next.status, 201);
  assert.equal((await next.json()).payment_in_no, 'RCV/26-27/0002');

  const report = await f.call('/reports/party-invoice-balances?from=2026-04-01&to=2026-04-30&as_of=2026-04-30');
  assert.equal(report.status, 200);
  const reportBody = await report.json();
  assert.equal(reportBody.transactions.find(row => row.client_ref === 'numbered-1')?.payment_in_no,
    'RCV/26-27/0001');
  const ledger = await f.call(`/parties/${id}/ledger?as_of=2026-04-30`);
  assert.equal(ledger.status, 200);
  assert.equal((await ledger.json()).entries.find(row => row.client_ref === 'numbered-1')?.payment_in_no,
    'RCV/26-27/0001');

  f.env.COMPANY_ID = 'other-company';
  await makeParty(f, { code: 'OTHER', name: 'Other tenant' });
  const otherId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'OTHER' AND company_id = 'other-company'").get().id;
  const otherReceipt = await f.call(`/parties/${otherId}/receipts`, {
    method: 'POST', body: { ...body, client_ref: 'other-company-receipt' },
  });
  assert.equal(otherReceipt.status, 201);
  assert.equal((await otherReceipt.json()).payment_in_no, 'RCV/26-27/0001');

  f.env.COMPANY_ID = 'default';
  await makeParty(f, { code: 'SUP', name: 'Supplier', party_type: 'supplier' });
  const payment = await f.call(`/parties/${partyId(f, 'SUP')}/payments`, {
    method: 'POST', body: { mode: 'bank', amount_paise: 500, client_ref: 'payment-no-series', txn_date: '2026-04-10' },
  });
  assert.equal(payment.status, 201);
  assert.equal((await payment.json()).payment_in_no, undefined);
});

test('a supplier bank payment posts Dr Creditors / Cr Bank', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'SUP', name: 'Supplier', party_type: 'supplier' });
  const id = partyId(f, 'SUP');
  const res = await f.call(`/parties/${id}/payments`, {
    method: 'POST',
    body: { mode: 'bank', amount_paise: 90000, client_ref: 'PAY-1', txn_date: '2026-04-10' },
  });
  assert.equal(res.status, 201, await res.text());
  assert.equal(acc(f.sqlite, '2000', 'debit_paise'), 90000, 'Creditors debited');
  assert.equal(acc(f.sqlite, '1010', 'credit_paise'), 90000, 'Bank credited');
  assert.equal(trialNet(f.sqlite), 0);
});

test('primary writer fences legacy party payments and receipts per company', async t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', JSON.stringify({ is_primary_writer: true }));
  await makeParty(f, { code: 'SUP-FENCED', name: 'Supplier', party_type: 'supplier' });
  await makeParty(f, { code: 'CUST-RECEIPT', name: 'Customer' });
  const supplierId = partyId(f, 'SUP-FENCED');
  const blocked = await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST', body: { mode: 'bank', amount_paise: 100, client_ref: 'PAY-FENCED', txn_date: '2026-04-10' },
  });
  assert.equal(blocked.status, 409, await blocked.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM party_transactions WHERE kind = 'payment'").get().n, 0);

  const receiptId = partyId(f, 'CUST-RECEIPT');
  const receipt = await f.call(`/parties/${receiptId}/receipts`, {
    method: 'POST', body: { mode: 'cash', amount_paise: 100, client_ref: 'RCPT-FENCE-UNCHANGED', txn_date: '2026-04-10' },
  });
  assert.equal(receipt.status, 409, await receipt.text());
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM party_transactions WHERE client_ref = ?')
    .get('RCPT-FENCE-UNCHANGED').n, 0);

  f.env.COMPANY_ID = 'another-company';
  await makeParty(f, { code: 'SUP-OTHER', name: 'Other supplier', party_type: 'supplier' });
  const otherId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'SUP-OTHER' AND company_id = 'another-company'").get().id;
  const allowed = await f.call(`/parties/${otherId}/payments`, {
    method: 'POST', body: { mode: 'bank', amount_paise: 100, client_ref: 'PAY-OTHER-COMPANY', txn_date: '2026-04-10' },
  });
  assert.equal(allowed.status, 201, await allowed.text());
});

test('primary writer fences legacy customer receipts per company and preserves other-company receipts', async t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', JSON.stringify({ is_primary_writer: true }));
  await makeParty(f, { code: 'CUST-FENCED', name: 'Customer', party_type: 'customer' });
  const customerId = partyId(f, 'CUST-FENCED');
  const blocked = await f.call(`/parties/${customerId}/receipts`, {
    method: 'POST', body: { mode: 'cash', amount_paise: 100, client_ref: 'RCPT-FENCED', txn_date: '2026-04-10' },
  });
  assert.equal(blocked.status, 409, await blocked.text());
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM party_transactions WHERE kind = 'receipt'").get().n, 0);

  f.env.COMPANY_ID = 'another-company';
  await makeParty(f, { code: 'CUST-OTHER', name: 'Other customer', party_type: 'customer' });
  const otherId = f.sqlite.prepare("SELECT id FROM parties WHERE code = 'CUST-OTHER' AND company_id = 'another-company'").get().id;
  const allowed = await f.call(`/parties/${otherId}/receipts`, {
    method: 'POST', body: { mode: 'cash', amount_paise: 100, client_ref: 'RCPT-OTHER-COMPANY', txn_date: '2026-04-10' },
  });
  assert.equal(allowed.status, 201, await allowed.text());
});

test('the same receipt reference is independently idempotent within each company', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'CUST-A', name: 'Company A customer' });
  const customerA = partyId(f, 'CUST-A');
  const body = { mode: 'cash', amount_paise: 750, client_ref: 'SHARED-RECEIPT-REF', txn_date: '2026-04-10' };
  const first = await f.call(`/parties/${customerA}/receipts`, { method: 'POST', body });
  assert.equal(first.status, 201, await first.clone().text());
  const retry = await f.call(`/parties/${customerA}/receipts`, { method: 'POST', body });
  assert.equal(retry.status, 200);
  assert.equal((await retry.json()).duplicate, true);

  f.env.COMPANY_ID = 'another-company';
  await makeParty(f, { code: 'CUST-B', name: 'Company B customer' });
  const customerB = f.sqlite.prepare("SELECT id FROM parties WHERE company_id = 'another-company' AND code = 'CUST-B'").get().id;
  const other = await f.call(`/parties/${customerB}/receipts`, { method: 'POST', body });
  assert.equal(other.status, 201, await other.clone().text());
  assert.notEqual((await other.json()).payment_in_no, null);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM party_transactions WHERE client_ref = ?')
    .get(body.client_ref).n, 2);
  assert.deepEqual(f.sqlite.prepare('SELECT company_id, party_id FROM party_transactions WHERE client_ref = ? ORDER BY company_id')
    .all(body.client_ref).map(row => [row.company_id, row.party_id]), [
    ['another-company', customerB], ['default', customerA],
  ]);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers WHERE ref = ?')
    .get(body.client_ref).n, 2);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?')
    .get('default', 'RCV', '26-27').n, 1);
  assert.equal(f.sqlite.prepare('SELECT last_no FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?')
    .get('another-company', 'RCV', '26-27').last_no, 1);
});

test('the same supplier payment reference is independently idempotent within each company', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'SUP-A', name: 'Company A supplier', party_type: 'supplier' });
  const supplierA = partyId(f, 'SUP-A');
  const body = { mode: 'bank', amount_paise: 750, client_ref: 'SHARED-PAYMENT-REF', txn_date: '2026-04-10' };
  const first = await f.call(`/parties/${supplierA}/payments`, { method: 'POST', body });
  assert.equal(first.status, 201, await first.clone().text());
  const retryA = await f.call(`/parties/${supplierA}/payments`, { method: 'POST', body });
  assert.equal(retryA.status, 200);
  assert.equal((await retryA.json()).duplicate, true);
  const changedA = await f.call(`/parties/${supplierA}/payments`, {
    method: 'POST', body: { ...body, amount_paise: 751 },
  });
  assert.equal(changedA.status, 409, await changedA.text());

  f.env.COMPANY_ID = 'another-company';
  await makeParty(f, { code: 'SUP-B', name: 'Company B supplier', party_type: 'supplier' });
  const supplierB = f.sqlite.prepare("SELECT id FROM parties WHERE company_id = 'another-company' AND code = 'SUP-B'").get().id;
  const firstB = await f.call(`/parties/${supplierB}/payments`, { method: 'POST', body });
  assert.equal(firstB.status, 201, await firstB.clone().text());
  const retryB = await f.call(`/parties/${supplierB}/payments`, { method: 'POST', body });
  assert.equal(retryB.status, 200);
  assert.equal((await retryB.json()).duplicate, true);
  const changedB = await f.call(`/parties/${supplierB}/payments`, {
    method: 'POST', body: { ...body, amount_paise: 751 },
  });
  assert.equal(changedB.status, 409, await changedB.text());

  assert.deepEqual(f.sqlite.prepare(`SELECT company_id, party_id, amount_paise FROM party_transactions
    WHERE kind = 'payment' AND client_ref = ? ORDER BY company_id`)
    .all(body.client_ref).map(row => [row.company_id, row.party_id, row.amount_paise]), [
    ['another-company', supplierB, 750], ['default', supplierA, 750],
  ]);
  assert.deepEqual(f.sqlite.prepare('SELECT company_id, type, ref FROM vouchers WHERE ref = ? ORDER BY company_id')
    .all(body.client_ref).map(row => [row.company_id, row.type, row.ref]), [
    ['another-company', 'party_payment', body.client_ref], ['default', 'party_payment', body.client_ref],
  ]);

  const reportB = await f.call('/reports/party-invoice-balances?from=1970-01-01&to=2099-12-31&as_of=2099-12-31');
  assert.equal(reportB.status, 200, await reportB.clone().text());
  const reportBBody = await reportB.json();
  assert.deepEqual(reportBBody.transactions.filter(row => row.client_ref === body.client_ref)
    .map(row => [row.party_id, row.kind, row.amount_paise]), [[supplierB, 'payment', 750]]);
  const ledgerB = await f.call(`/parties/${supplierB}/ledger?as_of=2099-12-31`);
  assert.equal(ledgerB.status, 200, await ledgerB.clone().text());
  const ledgerBBody = await ledgerB.json();
  assert.equal(ledgerBBody.party.id, supplierB);
  assert.deepEqual(ledgerBBody.entries.filter(row => row.client_ref === body.client_ref)
    .map(row => [row.type, row.amount_paise]), [['payment', 750]]);

  f.env.COMPANY_ID = 'default';
  const reportA = await f.call('/reports/party-invoice-balances?from=1970-01-01&to=2099-12-31&as_of=2099-12-31');
  assert.equal(reportA.status, 200, await reportA.clone().text());
  assert.deepEqual((await reportA.json()).transactions.filter(row => row.client_ref === body.client_ref)
    .map(row => [row.party_id, row.kind, row.amount_paise]), [[supplierA, 'payment', 750]]);
  const ledgerA = await f.call(`/parties/${supplierA}/ledger?as_of=2099-12-31`);
  assert.equal(ledgerA.status, 200, await ledgerA.clone().text());
  const ledgerABody = await ledgerA.json();
  assert.equal(ledgerABody.party.id, supplierA);
  assert.deepEqual(ledgerABody.entries.filter(row => row.client_ref === body.client_ref)
    .map(row => [row.type, row.amount_paise]), [['payment', 750]]);
});

test('D1 receipt trigger blocks only receipt inserts in the assigned company', t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', JSON.stringify({ is_primary_writer: true }));
  const customer = f.sqlite.prepare("INSERT INTO parties (company_id, code, name, party_type) VALUES ('default', 'TRIGGER-CUST', 'Customer', 'customer')").run().lastInsertRowid;
  assert.throws(() => f.sqlite.prepare(`INSERT INTO party_transactions
    (company_id, party_id, kind, mode, amount_paise, txn_date, client_ref, voucher_ref)
    VALUES ('default', ?, 'receipt', 'cash', 100, '2026-04-10', 'DIRECT-RECEIPT-BLOCKED', 'DIRECT-RECEIPT-BLOCKED')`).run(customer),
  /local_primary_writer_owns_party_receipts/);
  const remote = f.sqlite.prepare("INSERT INTO parties (company_id, code, name, party_type) VALUES ('another-company', 'TRIGGER-REMOTE-CUST', 'Remote Customer', 'customer')").run().lastInsertRowid;
  assert.doesNotThrow(() => f.sqlite.prepare(`INSERT INTO party_transactions
    (company_id, party_id, kind, mode, amount_paise, txn_date, client_ref, voucher_ref)
    VALUES ('another-company', ?, 'receipt', 'cash', 100, '2026-04-10', 'DIRECT-REMOTE-RECEIPT', 'DIRECT-REMOTE-RECEIPT')`).run(remote));
});

test('D1 party payment and receipt triggers fence only their own kinds in the assigned company', t => {
  const f = fixture(t);
  f.sqlite.prepare('INSERT INTO offline_sync_device_events (company_id, after_json) VALUES (?, ?)')
    .run('default', JSON.stringify({ is_primary_writer: true }));
  const supplier = f.sqlite.prepare("INSERT INTO parties (company_id, code, name, party_type) VALUES ('default', 'TRIGGER-SUP', 'Supplier', 'supplier')").run().lastInsertRowid;
  assert.throws(() => f.sqlite.prepare(`INSERT INTO party_transactions
    (company_id, party_id, kind, mode, amount_paise, txn_date, client_ref, voucher_ref)
    VALUES ('default', ?, 'payment', 'bank', 100, '2026-04-10', 'DIRECT-BLOCKED', 'DIRECT-BLOCKED')`).run(supplier),
  /local_primary_writer_owns_party_payments/);
  assert.throws(() => f.sqlite.prepare(`INSERT INTO party_transactions
    (company_id, party_id, kind, mode, amount_paise, txn_date, client_ref, voucher_ref)
    VALUES ('default', ?, 'receipt', 'cash', 100, '2026-04-10', 'DIRECT-RECEIPT', 'DIRECT-RECEIPT')`).run(supplier),
  /local_primary_writer_owns_party_receipts/);
  const remote = f.sqlite.prepare("INSERT INTO parties (company_id, code, name, party_type) VALUES ('another-company', 'REMOTE-SUP', 'Remote supplier', 'supplier')").run().lastInsertRowid;
  assert.doesNotThrow(() => f.sqlite.prepare(`INSERT INTO party_transactions
    (company_id, party_id, kind, mode, amount_paise, txn_date, client_ref, voucher_ref)
    VALUES ('another-company', ?, 'payment', 'bank', 100, '2026-04-10', 'DIRECT-REMOTE', 'DIRECT-REMOTE')`).run(remote));
});

test('receipts are idempotent; a reused ref for a different txn is a 409', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const body = { mode: 'cash', amount_paise: 1000, client_ref: 'DUP', txn_date: '2026-04-10' };
  const first = await f.call(`/parties/${id}/receipts`, { method: 'POST', body });
  assert.equal(first.status, 201);
  const dup = await f.call(`/parties/${id}/receipts`, { method: 'POST', body });
  const dupBody = await dup.json();
  assert.equal(dup.status, 200);
  assert.equal(dupBody.duplicate, true);
  const conflict = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: { ...body, amount_paise: 2000 },
  });
  assert.equal(conflict.status, 409, 'changed amount under same ref conflicts');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM party_transactions').get().n, 1);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, 1);
});

test('a receipt against a supplier (and payment against a customer) is a 409', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'SUP', name: 'Supplier', party_type: 'supplier' });
  await makeParty(f);
  const sup = partyId(f, 'SUP');
  const cust = partyId(f, 'ACME');
  const r = await f.call(`/parties/${sup}/receipts`, {
    method: 'POST', body: { mode: 'cash', amount_paise: 100, client_ref: 'X1', txn_date: '2026-04-10' },
  });
  assert.equal(r.status, 409, await r.text());
  const p = await f.call(`/parties/${cust}/payments`, {
    method: 'POST', body: { mode: 'cash', amount_paise: 100, client_ref: 'X2', txn_date: '2026-04-10' },
  });
  assert.equal(p.status, 409);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM vouchers').get().n, 0);
});

test('a credit mode is rejected (a receipt is real money, not a receivable)', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const res = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: { mode: 'credit', amount_paise: 100, client_ref: 'C1', txn_date: '2026-04-10' },
  });
  assert.equal(res.status, 400, await res.text());
});

// --- ledger / statement -----------------------------------------------------

test('the ledger reports opening balance and a running balance reduced by receipts', async t => {
  const f = fixture(t);
  await makeParty(f, {
    opening_balance_paise: 100000, opening_balance_dir: 'dr', opening_balance_as_on: '2026-04-01',
  });
  const id = partyId(f);
  await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: { mode: 'cash', amount_paise: 40000, client_ref: 'R1', txn_date: '2026-04-05' },
  });
  await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: { mode: 'upi', amount_paise: 10000, client_ref: 'R2', txn_date: '2026-04-09' },
  });

  const led = await (await f.call(`/parties/${id}/ledger?as_of=2026-04-15`)).json();
  assert.equal(led.party.party_type, 'customer');
  // opening 100000 - 40000 - 10000 = 50000 still owed by the customer
  assert.equal(led.outstanding_paise, 50000);
  assert.equal(led.entries.length, 3, 'opening + two receipts');
  assert.equal(led.entries[0].type, 'opening_balance');
  assert.equal(led.entries[0].balance_paise, 100000);
  assert.equal(led.entries[1].balance_paise, 60000);
  assert.equal(led.entries[2].balance_paise, 50000);
  // opening dated 2026-04-01, as_of 2026-04-15 => 14 days => 0_30 bucket
  assert.equal(led.aging['0_30'], 50000);
  assert.equal(led.aging['90_plus'], 0);
});

test('aging puts an old outstanding into the 90_plus bucket', async t => {
  const f = fixture(t);
  await makeParty(f, {
    opening_balance_paise: 70000, opening_balance_dir: 'dr', opening_balance_as_on: '2026-01-01',
  });
  const id = partyId(f);
  const led = await (await f.call(`/parties/${id}/ledger?as_of=2026-06-01`)).json();
  assert.equal(led.outstanding_paise, 70000);
  assert.equal(led.aging['90_plus'], 70000);
  assert.equal(led.aging['0_30'], 0);
});

test('a supplier ledger tracks what we owe them', async t => {
  const f = fixture(t);
  await makeParty(f, {
    code: 'SUP', name: 'Supplier', party_type: 'supplier',
    opening_balance_paise: 30000, opening_balance_dir: 'cr', opening_balance_as_on: '2026-04-01',
  });
  const id = partyId(f, 'SUP');
  await f.call(`/parties/${id}/payments`, {
    method: 'POST', body: { mode: 'bank', amount_paise: 12000, client_ref: 'P1', txn_date: '2026-04-10' },
  });
  const led = await (await f.call(`/parties/${id}/ledger?as_of=2026-04-20`)).json();
  // we owed 30000, paid 12000 => still owe 18000
  assert.equal(led.outstanding_paise, 18000);
});

// --- authorization ----------------------------------------------------------

test('the till token cannot record a receipt or read the ledger', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const post = await f.call(`/parties/${id}/receipts`, {
    token: TOKEN, method: 'POST', body: { mode: 'cash', amount_paise: 100, client_ref: 'T1', txn_date: '2026-04-10' },
  });
  assert.equal(post.status, 401);
  const read = await f.call(`/parties/${id}/ledger`, { token: TOKEN });
  assert.equal(read.status, 401);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM party_transactions').get().n, 0);
});

test('a receipt against an inactive party is a 409', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  await f.call(`/parties/${id}`, { method: 'PATCH', body: { is_active: 0 } });
  const res = await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: { mode: 'cash', amount_paise: 100, client_ref: 'I1', txn_date: '2026-04-10' },
  });
  assert.equal(res.status, 409, await res.text());
});

// --- credit-sale invoice attribution + per-entry aging ----------------------

const creditSale = (f, id, extra = {}) => f.call('/sales', {
  method: 'POST',
  body: {
    client_ref: `SALE-${Math.random().toString(36).slice(2, 12)}`,
    items: [{ id: 'espresso', qty: 1 }],
    payment_mode: 'credit',
    party_id: id,
    total: 1,            // client-claimed total; server recomputes and records its own
    ...extra,
  },
});

test('a credit sale attributed to a customer shows as an invoice in their ledger', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const sale = await creditSale(f, id, { client_ref: 'SALE-ABC12345', business_date: '2026-04-10' });
  assert.equal(sale.status, 201, await sale.text());

  // one party_invoices row was written for the credit sale
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM party_invoices').get().n, 1);

  const led = await (await f.call(`/parties/${id}/ledger?as_of=2026-04-20`)).json();
  const invoiceEntry = led.entries.find(e => e.type === 'invoice');
  assert.ok(invoiceEntry, 'invoice appears in the ledger');
  assert.equal(invoiceEntry.sale_ref, 'SALE-ABC12345');
  // the invoice raises the customer's outstanding by the server-computed total
  assert.equal(led.outstanding_paise, invoiceEntry.amount_paise);
  assert.ok(invoiceEntry.amount_paise > 0);
  // the stored receivable equals the sale's recorded total
  const saleTotal = f.sqlite.prepare('SELECT total_paise FROM sales WHERE client_ref = ?').get('SALE-ABC12345').total_paise;
  assert.equal(invoiceEntry.amount_paise, saleTotal);
});

test('a cash sale with a party is NOT attributed as an invoice (no receivable)', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  const sale = await f.call('/sales', {
    method: 'POST',
    body: { client_ref: 'SALE-CASH0001', items: [{ id: 'espresso', qty: 1 }], payment_mode: 'cash', party_id: id, total: 1 },
  });
  assert.equal(sale.status, 201, await sale.text());
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM party_invoices').get().n, 0, 'a paid sale creates no receivable');
  assert.equal(f.sqlite.prepare('SELECT party_id FROM sales WHERE client_ref = ?').get('SALE-CASH0001').party_id, id, 'cash sale keeps its customer attribution for item reports');
  const led = await (await f.call(`/parties/${id}/ledger`)).json();
  assert.equal(led.entries.filter(e => e.type === 'invoice').length, 0);
});

test('a sale attributed to a supplier party is a 409', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'SUP', name: 'Supplier', party_type: 'supplier' });
  const id = partyId(f, 'SUP');
  const sale = await creditSale(f, id);
  assert.equal(sale.status, 409, await sale.text());
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) n FROM party_invoices').get().n, 0);
});

test('a receipt settles the oldest invoice first and aging reflects each date', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  // two equal credit sales on different dates
  await creditSale(f, id, { client_ref: 'SALE-OLD00001', business_date: '2026-01-01' });
  await creditSale(f, id, { client_ref: 'SALE-NEW00001', business_date: '2026-05-20' });
  const unit = f.sqlite.prepare('SELECT total_paise FROM sales WHERE client_ref = ?').get('SALE-OLD00001').total_paise;
  // a receipt equal to one invoice settles the OLDEST invoice first (FIFO)
  await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: { mode: 'cash', amount_paise: unit, client_ref: 'RC-1', txn_date: '2026-05-25' },
  });

  const led = await (await f.call(`/parties/${id}/ledger?as_of=2026-06-01`)).json();
  // net outstanding = unit + unit - unit = unit (the newer invoice remains)
  assert.equal(led.outstanding_paise, unit);
  // the remaining amount is the 2026-05-20 invoice (~12 days old => 0_30);
  // the Jan invoice was fully settled, so nothing sits in 90_plus.
  assert.equal(led.aging['0_30'], unit);
  assert.equal(led.aging['90_plus'], 0);
});

test('a credit note refunded as credit reduces the linked customer balance in ledger and report', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  await creditSale(f, id, { client_ref: 'SALE-CN-BAL001', business_date: '2026-04-10' });
  const invoice = f.sqlite.prepare('SELECT amount_paise FROM party_invoices WHERE sale_ref = ?').get('SALE-CN-BAL001');
  const refundPaise = Math.floor(invoice.amount_paise / 2);
  f.sqlite.prepare(
    `INSERT INTO credit_notes (client_ref, sale_ref, original_invoice_date, note_date, registration,
                               stock_return_mode, refund_mode, total_paise, company_id)
     VALUES ('CN-CREDIT-BAL001', 'SALE-CN-BAL001', '2026-04-10', '2026-04-15', 'unregistered', 'none',
             'credit', ?, 'default')`,
  ).run(refundPaise);
  f.sqlite.prepare(
    `INSERT INTO credit_notes (client_ref, sale_ref, original_invoice_date, note_date, registration,
                               stock_return_mode, refund_mode, total_paise, company_id)
     VALUES ('CN-CASH-BAL001', 'SALE-CN-BAL001', '2026-04-10', '2026-04-16', 'unregistered', 'none',
             'cash', 25, 'default')`,
  ).run();
  f.sqlite.prepare(
    `INSERT INTO credit_notes (client_ref, sale_ref, original_invoice_date, note_date, registration,
                               stock_return_mode, refund_mode, total_paise, company_id)
     VALUES ('CN-FOREIGN-BAL01', 'SALE-CN-BAL001', '2026-04-10', '2026-04-16', 'unregistered', 'none',
             'credit', ?, 'another-company')`,
  ).run(refundPaise);

  const ledger = await (await f.call(`/parties/${id}/ledger?as_of=2026-04-20`)).json();
  assert.equal(ledger.outstanding_paise, invoice.amount_paise - refundPaise);
  assert.equal(ledger.entries.find(entry => entry.type === 'credit_note')?.amount_paise, refundPaise);

  const report = await (await f.call('/reports/party-balances?party_type=customer')).json();
  assert.equal(report.parties.find(row => row.id === id)?.outstanding_paise, invoice.amount_paise - refundPaise);
});

test('party invoice balances apply debtor receipts FIFO and credit notes to their source invoice', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  await creditSale(f, id, { client_ref: 'SALE-OPEN-OLD01', business_date: '2026-04-01' });
  await creditSale(f, id, { client_ref: 'SALE-OPEN-NEW01', business_date: '2026-04-02' });
  await creditSale(f, id, { client_ref: 'SALE-OPEN-CRED01', business_date: '2026-04-03' });
  await creditSale(f, id, { client_ref: 'SALE-OPEN-PARTC01', business_date: '2026-04-04' });
  const oldAmount = f.sqlite.prepare('SELECT amount_paise FROM party_invoices WHERE sale_ref = ?').get('SALE-OPEN-OLD01').amount_paise;
  const newAmount = f.sqlite.prepare('SELECT amount_paise FROM party_invoices WHERE sale_ref = ?').get('SALE-OPEN-NEW01').amount_paise;
  const creditedAmount = f.sqlite.prepare('SELECT amount_paise FROM party_invoices WHERE sale_ref = ?').get('SALE-OPEN-CRED01').amount_paise;
  const partialCreditAmount = f.sqlite.prepare('SELECT amount_paise FROM party_invoices WHERE sale_ref = ?').get('SALE-OPEN-PARTC01').amount_paise;
  const notePaise = Math.floor(newAmount / 3);
  f.sqlite.prepare(
    `INSERT INTO credit_notes (client_ref, sale_ref, original_invoice_date, note_date, registration,
                               stock_return_mode, refund_mode, total_paise, company_id)
     VALUES ('CN-OPEN-NEW01', 'SALE-OPEN-NEW01', '2026-04-02', '2026-04-03', 'unregistered', 'none',
             'credit', ?, 'default')`,
  ).run(notePaise);
  f.sqlite.prepare(
    `INSERT INTO credit_notes (client_ref, sale_ref, original_invoice_date, note_date, registration,
                               stock_return_mode, refund_mode, total_paise, company_id)
     VALUES ('CN-OPEN-CRED01', 'SALE-OPEN-CRED01', '2026-04-03', '2026-04-05', 'unregistered', 'none',
             'credit', ?, 'default')`,
  ).run(creditedAmount);
  f.sqlite.prepare(
    `INSERT INTO credit_notes (client_ref, sale_ref, original_invoice_date, note_date, registration,
                               stock_return_mode, refund_mode, total_paise, company_id)
     VALUES ('CN-OPEN-PARTC01', 'SALE-OPEN-PARTC01', '2026-04-04', '2026-04-06', 'unregistered', 'none',
             'credit', ?, 'default')`,
  ).run(Math.floor(partialCreditAmount / 4));
  await f.call(`/parties/${id}/receipts`, {
    method: 'POST', body: { mode: 'cash', amount_paise: oldAmount + 50, client_ref: 'RCPT-OPEN-1', txn_date: '2026-04-04' },
  });
  const foreignParty = f.sqlite.prepare(
    `INSERT INTO parties (company_id, code, name, party_type) VALUES ('other-company', 'REMOTE', 'Remote Party', 'customer')`,
  ).run().lastInsertRowid;
  f.sqlite.prepare(
    `INSERT INTO party_transactions (company_id, party_id, kind, mode, amount_paise, txn_date, client_ref, voucher_ref)
     VALUES ('other-company', ?, 'receipt', 'cash', 9000, '2026-04-08', 'RCPT-FOREIGN-1', 'V-REMOTE')`,
  ).run(foreignParty);
  f.sqlite.prepare(
    `INSERT INTO party_invoices (company_id, party_id, sale_ref, amount_paise, invoice_date)
     VALUES ('other-company', ?, 'SALE-FOREIGN-01', 9000, '2026-04-05 18:30:00')`,
  ).run(foreignParty);
  const response = await f.call('/reports/party-invoice-balances?from=2026-04-01&to=2026-04-30&as_of=2026-04-30');
  assert.equal(response.status, 200, await response.clone().text());
  const result = await response.json();
  assert.equal(result.invoices.length, 4, JSON.stringify(result));
  const rows = Object.fromEntries(result.invoices.map(row => [row.sale_ref, row]));
  assert.equal(rows['SALE-OPEN-OLD01'].outstanding_paise, 0);
  assert.equal(rows['SALE-OPEN-OLD01'].status, 'paid');
  assert.equal(rows['SALE-OPEN-OLD01'].paid_paise, oldAmount);
  assert.equal(rows['SALE-OPEN-NEW01'].credit_note_paise, notePaise);
  assert.equal(rows['SALE-OPEN-NEW01'].paid_paise, 50);
  assert.equal(rows['SALE-OPEN-NEW01'].outstanding_paise, newAmount - notePaise - 50);
  assert.equal(rows['SALE-OPEN-NEW01'].status, 'partial');
  assert.equal(rows['SALE-OPEN-CRED01'].outstanding_paise, 0);
  assert.equal(rows['SALE-OPEN-CRED01'].paid_paise, 0);
  assert.equal(rows['SALE-OPEN-CRED01'].status, 'credited');
  assert.equal(rows['SALE-OPEN-PARTC01'].paid_paise, 0);
  assert.ok(rows['SALE-OPEN-PARTC01'].outstanding_paise > 0);
  assert.equal(rows['SALE-OPEN-PARTC01'].status, 'partial_credit');
  assert.deepEqual(result.transactions.map(row => [row.client_ref, row.status, row.used_paise, row.unused_paise]), [
    ['RCPT-OPEN-1', 'used', oldAmount + 50, 0],
  ]);
  assert.equal((await f.call('/reports/party-invoice-balances?from=2026-02-31&to=2026-04-30')).status, 400);
  assert.equal((await f.call('/reports/party-invoice-balances', { token: TOKEN })).status, 401);
});

test('all-time unpaid invoice summary includes older financial years and caps the oldest list', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'CUST', name: 'Customer' });
  const id = partyId(f, 'CUST');
  const refs = [
    ['SALE-HIST-0001', '2024-04-01'],
    ['SALE-HIST-0002', '2024-05-01'],
    ['SALE-HIST-0003', '2024-06-01'],
    ['SALE-HIST-0004', '2024-07-01'],
    ['SALE-HIST-0005', '2024-08-01'],
    ['SALE-HIST-0006', '2024-09-01'],
    ['SALE-CURRENT-01', '2026-04-02'],
  ];
  for (const [client_ref, business_date] of refs) {
    const response = await creditSale(f, id, { client_ref, business_date });
    assert.equal(response.status, 201, await response.text());
  }
  const foreignParty = f.sqlite.prepare(
    `INSERT INTO parties (company_id, code, name, party_type) VALUES ('other-company', 'REMOTE', 'Remote Party', 'customer')`,
  ).run().lastInsertRowid;
  f.sqlite.prepare(
    `INSERT INTO party_invoices (company_id, party_id, sale_ref, amount_paise, invoice_date)
     VALUES ('other-company', ?, 'SALE-FOREIGN-OLD', 9000, '2024-03-31 18:30:00')`,
  ).run(foreignParty);

  const response = await f.call('/reports/party-invoice-balances?from=2026-04-01&to=2026-04-30&as_of=2026-04-30');
  assert.equal(response.status, 200, await response.clone().text());
  const report = await response.json();
  const summary = report.all_time_open_invoices;
  assert.ok(summary, 'report includes the additive all-time open-invoice summary');
  assert.equal(report.invoices.length, 1, 'existing invoice rows retain financial-year filtering');
  assert.equal(summary.total_outstanding_paise,
    f.sqlite.prepare('SELECT SUM(amount_paise) AS total FROM party_invoices WHERE company_id = ?').get('default').total);
  assert.deepEqual(summary.invoices.map(row => row.sale_ref), refs.slice(0, 5).map(([ref]) => ref));
  assert.equal(summary.invoices.length, 5);
  assert.equal(summary.has_more, true);
  assert.ok(summary.invoices.every(row => row.party_id === id && row.outstanding_paise > 0));
});

test('party invoice balance report exposes FIFO-used payins and completed payouts for Home', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'CUST', name: 'Customer' });
  await makeParty(f, { code: 'SUP', name: 'Supplier', party_type: 'supplier' });
  const customerId = partyId(f, 'CUST');
  const supplierId = partyId(f, 'SUP');
  const purchaseResponse = await f.call('/purchases', {
    method: 'POST', body: {
      party_id: supplierId, supplier_name: 'Supplier', supplier_inv_no: 'SUP-HOME-1',
      payment_mode: 'credit', business_date: '2026-04-10',
      lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 10000 }],
    },
  });
  assert.equal(purchaseResponse.status, 201, await purchaseResponse.text());
  const purchase = f.sqlite.prepare('SELECT id, party_id, company_id, invoice_date, payment_mode, total_paise FROM purchases WHERE supplier_inv_no = ?').get('SUP-HOME-1');
  assert.equal(purchase.party_id, supplierId, JSON.stringify(purchase));
  const linkedPurchases = f.sqlite.prepare(`
    SELECT p.id, p.company_id, p.invoice_date, p.party_id, p.payment_mode, pt.party_type
    FROM purchases p JOIN parties pt ON pt.id = p.party_id AND pt.company_id = p.company_id AND pt.party_type = 'supplier'
    WHERE p.company_id = 'default'
  `).all();
  assert.equal(linkedPurchases.length, 1, JSON.stringify({ purchase, linkedPurchases }));
  const secondPurchaseResponse = await f.call('/purchases', {
    method: 'POST', body: {
      party_id: supplierId, supplier_name: 'Supplier', supplier_inv_no: 'SUP-HOME-2',
      payment_mode: 'credit', business_date: '2026-04-11',
      lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 20000 }],
    },
  });
  assert.equal(secondPurchaseResponse.status, 201, await secondPurchaseResponse.text());
  const secondPurchase = f.sqlite.prepare('SELECT id, total_paise FROM purchases WHERE supplier_inv_no = ?').get('SUP-HOME-2');
  const remotePartyInsert = f.sqlite.prepare(
    `INSERT INTO parties (company_id, code, name, party_type) VALUES ('another-company', 'REMOTE-SUP', 'Remote Supplier', 'supplier')`,
  ).run();
  const remotePurchase = f.sqlite.prepare(
    `INSERT INTO purchases (company_id, party_id, supplier_name, supplier_inv_no, invoice_date, total_paise, payment_mode)
     VALUES ('another-company', ?, 'Remote Supplier', 'REMOTE-PURCHASE', '2026-04-09', 9000, 'credit')`,
  ).run(remotePartyInsert.lastInsertRowid);
  await f.call(`/parties/${customerId}/receipts`, {
    method: 'POST', body: { mode: 'cash', amount_paise: 1250, client_ref: 'RCPT-HOME-1', txn_date: '2026-04-12' },
  });
  await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST', body: { mode: 'bank', amount_paise: purchase.total_paise + 200, client_ref: 'PAY-HOME-1', txn_date: '2026-04-13' },
  });
  await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST', body: { mode: 'bank', amount_paise: secondPurchase.total_paise - 200 + 100, client_ref: 'PAY-HOME-2', txn_date: '2026-04-14' },
  });
  await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST', body: { mode: 'bank', amount_paise: 75, client_ref: 'PAY-HOME-3', txn_date: '2026-04-15' },
  });

  const response = await f.call('/reports/party-invoice-balances?from=1970-01-01&to=2099-12-31&as_of=2099-12-31');
  assert.equal(response.status, 200, await response.clone().text());
  const result = await response.json();
  assert.deepEqual(result.transactions.map(row => [row.kind, row.status, row.used_paise, row.unused_paise]), [
    ['receipt', 'unused', 0, 1250],
    ['payment', 'used', purchase.total_paise + 200, 0],
    ['payment', 'partially_used', secondPurchase.total_paise - 200, 100],
    ['payment', 'unused', 0, 75],
  ]);
  assert.deepEqual(result.transactions.map(row => row.party_name), ['Customer', 'Supplier', 'Supplier', 'Supplier']);
  assert.deepEqual(result.purchases.map(row => [row.purchase_id, row.party_name, row.status, row.paid_paise, row.outstanding_paise]), [
    [purchase.id, 'Supplier', 'paid', purchase.total_paise, 0],
    [secondPurchase.id, 'Supplier', 'paid', secondPurchase.total_paise, 0],
  ], JSON.stringify(result));
  assert.ok(result.purchases.every(row => row.purchase_id !== remotePurchase.lastInsertRowid), 'purchase balances must stay company-scoped');
  assert.deepEqual(result.transactions.map(row => row.transaction_date), ['2026-04-12', '2026-04-13', '2026-04-14', '2026-04-15']);
});

test('receipts and payouts preserve editable invoice allocations and unapplied amounts', async t => {
  const f = fixture(t);
  await makeParty(f);
  await makeParty(f, { code: 'SUP', name: 'Supplier', party_type: 'supplier' });
  const customerId = partyId(f);
  const supplierId = partyId(f, 'SUP');
  await creditSale(f, customerId, { client_ref: 'SALE-ALLOC-OLD01', business_date: '2026-04-01' });
  await creditSale(f, customerId, { client_ref: 'SALE-ALLOC-NEW01', business_date: '2026-04-02' });
  const oldInvoice = f.sqlite.prepare('SELECT amount_paise FROM party_invoices WHERE sale_ref = ?').get('SALE-ALLOC-OLD01');
  const newInvoice = f.sqlite.prepare('SELECT amount_paise FROM party_invoices WHERE sale_ref = ?').get('SALE-ALLOC-NEW01');
  const receiptAmount = 500;
  const receipt = await f.call(`/parties/${customerId}/receipts`, {
    method: 'POST', body: {
      mode: 'cash', amount_paise: receiptAmount, client_ref: 'RCPT-MANUAL-ALLOC', txn_date: '2026-04-10',
      allocations: [{ document_ref: 'SALE-ALLOC-NEW01', amount_paise: 300 }],
    },
  });
  assert.equal(receipt.status, 201, await receipt.text());

  const purchaseResponse = await f.call('/purchases', {
    method: 'POST', body: {
      party_id: supplierId, supplier_name: 'Supplier', supplier_inv_no: 'ALLOC-SUP-1',
      payment_mode: 'credit', business_date: '2026-04-03',
      lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 10000 }],
    },
  });
  assert.equal(purchaseResponse.status, 201, await purchaseResponse.text());
  const purchase = f.sqlite.prepare('SELECT id, total_paise FROM purchases WHERE supplier_inv_no = ?').get('ALLOC-SUP-1');
  const payout = await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST', body: {
      mode: 'bank', amount_paise: 700, client_ref: 'PAY-MANUAL-ALLOC', txn_date: '2026-04-11',
      allocations: [{ document_ref: String(purchase.id), amount_paise: 400 }],
    },
  });
  assert.equal(payout.status, 201, await payout.text());

  const report = await f.call('/reports/party-invoice-balances?from=1970-01-01&to=2099-12-31&as_of=2099-12-31');
  assert.equal(report.status, 200, await report.clone().text());
  const result = await report.json();
  const invoiceRows = Object.fromEntries(result.invoices.map(row => [row.sale_ref, row]));
  assert.equal(invoiceRows['SALE-ALLOC-OLD01'].outstanding_paise, oldInvoice.amount_paise);
  assert.equal(invoiceRows['SALE-ALLOC-NEW01'].outstanding_paise, newInvoice.amount_paise - 300);
  const receiptRow = result.transactions.find(row => row.client_ref === 'RCPT-MANUAL-ALLOC');
  assert.equal(receiptRow.used_paise, 300);
  assert.equal(receiptRow.unused_paise, 200);
  assert.equal(receiptRow.allocation_mode, 'manual');
  assert.deepEqual(receiptRow.allocations, [{
    document_kind: 'sale_invoice', document_ref: 'SALE-ALLOC-NEW01', amount_paise: 300,
  }]);
  const purchaseRow = result.purchases.find(row => row.purchase_id === purchase.id);
  assert.equal(purchaseRow.outstanding_paise, purchase.total_paise - 400);
  const payoutRow = result.transactions.find(row => row.client_ref === 'PAY-MANUAL-ALLOC');
  assert.equal(payoutRow.used_paise, 400);
  assert.equal(payoutRow.unused_paise, 300);
  assert.deepEqual(payoutRow.allocations, [{
    document_kind: 'purchase_invoice', document_ref: String(purchase.id), amount_paise: 400,
  }]);
  assert.equal(trialNet(f.sqlite), 0);

  const duplicateWithChangedAllocation = await f.call(`/parties/${customerId}/receipts`, {
    method: 'POST', body: {
      mode: 'cash', amount_paise: receiptAmount, client_ref: 'RCPT-MANUAL-ALLOC', txn_date: '2026-04-10',
      allocations: [{ document_ref: 'SALE-ALLOC-OLD01', amount_paise: 300 }],
    },
  });
  assert.equal(duplicateWithChangedAllocation.status, 409);
  const foreignAllocation = await f.call(`/parties/${customerId}/receipts`, {
    method: 'POST', body: {
      mode: 'cash', amount_paise: 100, client_ref: 'RCPT-FOREIGN-ALLOC', txn_date: '2026-04-10',
      allocations: [{ document_ref: 'SALE-FOREIGN-001', amount_paise: 100 }],
    },
  });
  assert.equal(foreignAllocation.status, 409);
  const onAccount = await f.call(`/parties/${customerId}/receipts`, {
    method: 'POST', body: {
      mode: 'cash', amount_paise: 123, client_ref: 'RCPT-ON-ACCOUNT', txn_date: '2026-04-10', allocations: [],
    },
  });
  assert.equal(onAccount.status, 201, await onAccount.text());
  const onAccountReport = await (await f.call(
    '/reports/party-invoice-balances?from=1970-01-01&to=2099-12-31&as_of=2099-12-31',
  )).json();
  const onAccountRow = onAccountReport.transactions.find(row => row.client_ref === 'RCPT-ON-ACCOUNT');
  assert.equal(onAccountRow.allocation_mode, 'manual');
  assert.deepEqual(onAccountRow.allocations, []);
  assert.equal(onAccountRow.used_paise, 0);
  assert.equal(onAccountRow.unused_paise, 123);
  assert.throws(() => f.sqlite.prepare(`UPDATE party_transaction_allocations
    SET amount_paise = 250 WHERE company_id = 'default' AND client_ref = 'RCPT-MANUAL-ALLOC'`).run(),
  /immutable/);
});

test('an unpaid old invoice ages into 90_plus', async t => {
  const f = fixture(t);
  await makeParty(f);
  const id = partyId(f);
  await creditSale(f, id, { client_ref: 'SALE-STALE001', business_date: '2026-01-01' });
  const led = await (await f.call(`/parties/${id}/ledger?as_of=2026-06-01`)).json();
  assert.equal(led.aging['90_plus'], led.outstanding_paise);
  assert.ok(led.outstanding_paise > 0);
  assert.equal(led.aging['0_30'], 0);
});



test('purchase stores a validated supplier party link', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'SUP', name: 'Supplier', party_type: 'supplier' });
  const id = partyId(f, 'SUP');
  const res = await f.call('/purchases', {
    method: 'POST',
    body: { party_id: id, supplier_name: 'Supplier', supplier_inv_no: 'SUP-ITEM-1', business_date: '2026-04-12', lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 100 }] },
  });
  assert.equal(res.status, 201, await res.text());
  assert.equal(f.sqlite.prepare('SELECT party_id FROM purchases WHERE supplier_inv_no = ?').get('SUP-ITEM-1').party_id, id);
});

test('purchase retries are idempotent and returnable purchases are company-scoped', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'SUP', name: 'Supplier', party_type: 'supplier' });
  const supplierId = partyId(f, 'SUP');
  const payload = {
    client_ref: 'PURCHASE-RETRY-001', party_id: supplierId, supplier_name: 'Supplier',
    supplier_inv_no: 'SUP-RETRY-1', payment_mode: 'credit', business_date: '2026-04-12',
    lines: [{ product_id: 'espresso', qty: 2, taxable_paise: 1000 }],
  };
  const first = await f.call('/purchases', { method: 'POST', body: payload });
  assert.equal(first.status, 201, await first.clone().text());
  const firstBody = await first.json();
  const duplicate = await f.call('/purchases', { method: 'POST', body: payload });
  assert.equal(duplicate.status, 200, await duplicate.clone().text());
  const duplicateBody = await duplicate.json();
  assert.equal(duplicateBody.duplicate, true);
  assert.equal(duplicateBody.purchase_id, firstBody.purchase_id);
  assert.equal(duplicateBody.total_paise, firstBody.total_paise);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM purchases').get().n, 1);

  const reused = await f.call('/purchases', {
    method: 'POST', body: { ...payload, lines: [{ product_id: 'espresso', qty: 3, taxable_paise: 1000 }] },
  });
  assert.equal(reused.status, 409);

  const returnable = await f.call('/purchases/returnable');
  assert.equal(returnable.status, 200, await returnable.clone().text());
  const rows = await returnable.json();
  assert.equal(rows.purchases.length, 1);
  assert.equal(rows.purchases[0].supplier_name, 'Supplier');
  assert.equal(rows.purchases[0].lines[0].returnable_qty, 2);

  const legacyClient = await f.call('/purchases', {
    method: 'POST', body: {
      party_id: supplierId, supplier_name: 'Supplier', supplier_inv_no: 'SUP-LEGACY-1',
      payment_mode: 'credit', lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 500 }],
    },
  });
  assert.equal(legacyClient.status, 201, await legacyClient.clone().text());

  f.env.COMPANY_ID = 'another-company';
  assert.deepEqual((await (await f.call('/purchases/returnable')).json()).purchases, []);
});

test('item-by-party report shows saved sales and purchase links for the selected period', async t => {
  const f = fixture(t);
  await makeParty(f, { code: 'CUST', name: 'Customer', party_type: 'customer' });
  await makeParty(f, { code: 'SUP', name: 'Supplier', party_type: 'supplier' });
  const customerId = partyId(f, 'CUST');
  const supplierId = partyId(f, 'SUP');
  const sale = await f.call('/sales', { method: 'POST', body: { client_ref: 'SALE-ITEMPTY001', party_id: customerId, payment_mode: 'cash', business_date: '2026-04-10', total: 1, items: [{ id: 'espresso', qty: 1 }] } });
  assert.equal(sale.status, 201, await sale.text());
  const purchase = await f.call('/purchases', { method: 'POST', body: { party_id: supplierId, supplier_name: 'Supplier', supplier_inv_no: 'BUY-ITEMPTY001', business_date: '2026-04-11', lines: [{ product_id: 'espresso', qty: 1, taxable_paise: 100 }] } });
  assert.equal(purchase.status, 201, await purchase.text());
  const response = await f.call('/reports/item-party-activity?from=2020-01-01&to=2035-01-01');
  assert.equal(response.status, 200);
  const report = await response.json();
  assert.ok(report.items.some(row => row.product_id === 'espresso' && row.party_id === customerId && row.sale_qty === 1), JSON.stringify(report.items));
  assert.ok(report.items.some(row => row.product_id === 'espresso' && row.party_id === supplierId && row.purchase_qty === 1), JSON.stringify(report.items));
  const itemResponse = await f.call('/reports/item-party-activity?product_id=espresso&from=2020-01-01&to=2035-01-01');
  assert.equal(itemResponse.status, 200);
  assert.ok((await itemResponse.json()).items.every(row => row.product_id === 'espresso'));
  f.env.COMPANY_ID = 'another-company';
  const isolated = await (await f.call('/reports/item-party-activity?from=2020-01-01&to=2035-01-01')).json();
  assert.deepEqual(isolated.items, [], 'party item report must not leak another company’s documents');
});

test('dashboard party balances match party ledgers and stay company-scoped', async t => {
  const f = fixture(t);
  await makeParty(f, {
    code: 'CUST', name: 'Customer', party_type: 'customer',
    opening_balance_paise: 100000, opening_balance_dir: 'dr', opening_balance_as_on: '2026-04-01',
  });
  await makeParty(f, {
    code: 'SUP', name: 'Supplier', party_type: 'supplier',
    opening_balance_paise: 75000, opening_balance_dir: 'cr', opening_balance_as_on: '2026-04-01',
  });
  const customerId = partyId(f, 'CUST');
  const supplierId = partyId(f, 'SUP');
  await creditSale(f, customerId, { client_ref: 'SALE-BALANCE01', business_date: '2026-04-10' });
  const invoicePaise = f.sqlite.prepare('SELECT amount_paise FROM party_invoices WHERE party_id = ?').get(customerId).amount_paise;
  await f.call(`/parties/${customerId}/receipts`, {
    method: 'POST', body: { mode: 'cash', amount_paise: 25000, client_ref: 'RCPT-BALANCE01', txn_date: '2026-04-11' },
  });
  await f.call(`/parties/${supplierId}/payments`, {
    method: 'POST', body: { mode: 'bank', amount_paise: 20000, client_ref: 'PAY-BALANCE01', txn_date: '2026-04-11' },
  });
  await f.call(`/parties/${customerId}`, { method: 'PATCH', body: { is_active: false } });

  f.env.COMPANY_ID = 'other-company';
  await makeParty(f, { code: 'OTHER', name: 'Other tenant', party_type: 'customer',
    opening_balance_paise: 500000, opening_balance_dir: 'dr', opening_balance_as_on: '2026-04-01' });
  f.env.COMPANY_ID = 'default';

  const customersResponse = await f.call('/reports/party-balances?party_type=customer');
  assert.equal(customersResponse.status, 200);
  const customers = await customersResponse.json();
  assert.deepEqual(customers.parties.map(row => row.id), [customerId]);
  assert.equal(customers.parties[0].outstanding_paise, 100000 + invoicePaise - 25000);
  const customerLedger = await (await f.call(`/parties/${customerId}/ledger`)).json();
  assert.equal(customers.parties[0].outstanding_paise, customerLedger.outstanding_paise);

  const suppliersResponse = await f.call('/reports/party-balances?party_type=supplier');
  const suppliers = await suppliersResponse.json();
  assert.equal(suppliers.parties[0].id, supplierId);
  const supplierLedger = await (await f.call(`/parties/${supplierId}/ledger`)).json();
  assert.equal(suppliers.parties[0].outstanding_paise, supplierLedger.outstanding_paise);

  assert.equal((await f.call('/reports/party-balances', { token: TOKEN })).status, 401);
  assert.equal((await f.call('/reports/party-balances?party_type=invalid')).status, 400);
});
