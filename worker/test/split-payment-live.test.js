/**
 * Opt-in Phase 2 HTTP + real local D1 verification (spec §§2, 6, 8).
 * Run directly with Windows Node.js 22+ from worker/:
 *   $env:POS_API='http://127.0.0.1:8817'; $env:POS_TOKEN='test-token';
 *   $env:POS_ADMIN_TOKEN='admin-token-x'; node --test test/split-payment-live.test.js
 *
 * Setup: docs/local-phase2-verification.md (apply only 0001–0005 + 0007–0008).
 * This file never starts a server or applies migrations. SQL is read-only;
 * fixtures are created through the real admin API and retained for inspection.
 * Run alone: global counts/numbering snapshots require an otherwise idle DB.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const API = 'http://127.0.0.1:8817';
const TOKEN = 'test-token';
const ADMIN = 'admin-token-x';
const DATABASE = 'pos-local-phase2-verify';
const DUMMY_ID = '00000000-0000-0000-0000-000000000007';
const WORKER_PATH = fileURLToPath(new URL('../', import.meta.url));
const CONFIG_PATH = fileURLToPath(new URL('../../.cloud-verification/local-wrangler.jsonc', import.meta.url));
const PERSIST_PATH = fileURLToPath(new URL('../../.cloud-verification/local-d1', import.meta.url));
const WRANGLER_PATH = fileURLToPath(new URL('../node_modules/wrangler/bin/wrangler.js', import.meta.url));
const MIGRATIONS = [
  '0001_initial.sql',
  '0002_foundation.sql',
  '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql',
  '0004_refunds.sql',
  '0005_actor_identity.sql',
  '0007_sale_payments.sql',
  '0008_supplier_returns.sql',
  '0009_service_rate_cards.sql',
  '0026_core_financial_company_scope.sql', '0027_credit_note_company_scope.sql',
  '0040_locations.sql',
].map(amount => ({
        name: `invalid amount ${JSON.stringify(amount)}`,
        over: { payments: [{ payment_mode: 'cash', amount_paise: amount }] },
        error: /positive safe integer/,
      })),
      { name: 'overflowing settlement sum', over: { payments: [
        { payment_mode: 'cash', amount_paise: Number.MAX_SAFE_INTEGER },
        { payment_mode: 'upi', amount_paise: 1 },
      ] }, error: /total is too large/ },
      { name: 'legacy mode combined with allocations', over: { payment_mode: 'bank', payments: split() }, error: /cannot be combined/ },
      { name: 'underpayment despite matching client total', over: { total: 499, payments: [
        { payment_mode: 'cash', amount_paise: 200 }, { payment_mode: 'upi', amount_paise: 299 },
      ] }, error: /server-computed sale total/, received: 499 },
      { name: 'overpayment', over: { payments: [
        { payment_mode: 'cash', amount_paise: 200 }, { payment_mode: 'upi', amount_paise: 301 },
      ] }, error: /server-computed sale total/, received: 501 },
      { name: 'malformed JSON', raw: true, error: /malformed json/ },
    ];
    for (const scenario of bad) {
      await invalid.test(scenario.name, async () => {
        const body = { ...saleBody(id), ...scenario.over };
        const before = snapshot(id, body.client_ref);
        assertNoSale(before);
        const result = await requestJson('/sales', 400, {
          method: 'POST', raw: scenario.raw,
          body: scenario.raw ? `{"client_ref":"${body.client_ref}","payments":` : body,
        });
        assert.match(result.error, scenario.error);
        if (scenario.received !== undefined) {
          integerColumns([result], ['expected_paise', 'received_paise']);
          assert.equal(result.expected_paise, 500);
          assert.equal(result.received_paise, scenario.received);
        }
        const after = snapshot(id, body.client_ref);
        assertNoSale(after);
        assert.deepEqual(after, before, `${scenario.name} changed sale/payment/ledger/stock/sequence state`);
        await assertBooksBalance();
      });
    }
    await invalid.test('overstock returns 409 with no effect', async () => {
      // Ten units cost the customer 2500 paise: a whole-rupee total, so the
      // payment check succeeds regardless of the existing rounding setting.
      const body = {
        ...saleBody(id), total: 2500, items: [{ id, qty: 10 }],
        payments: [
          { payment_mode: 'cash', amount_paise: 1000 }, { payment_mode: 'upi', amount_paise: 1500 },
        ],
      };
      const before = snapshot(id, body.client_ref);
      assertNoSale(before);
      const result = await requestJson('/sales', 409, { method: 'POST', body });
      assert.match(result.error, /insufficient stock/);
      assert.equal(result.product, id);
      integerColumns([result], ['available']);
      assert.equal(result.available, 8);
      const after = snapshot(id, body.client_ref);
      assertNoSale(after);
      assert.deepEqual(after, before, 'Overstock must not consume stock, post money or advance a number');
      await assertBooksBalance();
    });

    await invalid.test('linked supplier debit note removes exact stock/input tax and retries safely', async () => {
      await requestJson('/settings', 200, {
        method: 'PUT', admin: true,
        body: { gst_registration: 'regular', state_code: '19', round_off_enabled: false },
      });
      const id = newRef(true);
      await requestJson('/items', 201, {
        method: 'POST', admin: true,
        body: {
          id, name: 'Live debit-note fixture', kind: 'good', price: 500,
          gst_rate_bps: 1800, tax_code: '2106', unit: 'PCS', price_mode: 'exclusive',
        },
      });
      const supplierRef = newRef();
      await requestJson('/purchases', 201, {
        method: 'POST', admin: true,
        body: {
          supplier_name: 'Live supplier', supplier_inv_no: supplierRef,
          supplier_state: '19', payment_mode: 'credit',
          lines: [{ product_id: id, qty: 3, taxable_paise: 1000 }],
        },
      });
      const product = quoteGenerated(id);
      const supplier = quoteGenerated(supplierRef);
      const [purchaseRows] = readD1([
        `SELECT id FROM purchases WHERE supplier_inv_no = ${supplier} ORDER BY id DESC`,
      ]);
      assert.equal(purchaseRows.length, 1);
      const purchaseId = purchaseRows[0].id;
      const [lineRows] = readD1([
        `SELECT id FROM purchase_lines WHERE purchase_id = ${purchaseId} AND product_id = ${product} ORDER BY id DESC`,
      ]);
      assert.equal(lineRows.length, 1);
      const purchaseLineId = lineRows[0].id;
      const clientRef = newRef();
      const body = {
        client_ref: clientRef, original_purchase_id: purchaseId,
        lines: [{ purchase_line_id: purchaseLineId, qty: 1 }],
        reason: 'wrong_item', note_date: new Date().toISOString().slice(0, 10),
      };
      const result = await requestJson('/debit-notes', 201, { method: 'POST', admin: true, body });
      assert.match(result.debit_note_no, /^DN\/\d{2}-\d{2}\/\d{4}$/);
      const [note, lot, line, journal, counts] = readD1([
        `SELECT stock_cost_paise, cgst_paise, sgst_paise, igst_paise, total_paise
           FROM purchase_debit_notes WHERE client_ref = ${quoteGenerated(clientRef)}`,
        `SELECT qty_remaining, cost_remaining_paise FROM stock_lots
          WHERE purchase_line_id = ${purchaseLineId}`,
        `SELECT returnable_qty, stock_cost_returnable_paise FROM purchase_lines
          WHERE id = ${purchaseLineId}`,
        `SELECT vl.account_code, vl.debit_paise, vl.credit_paise
           FROM voucher_lines vl JOIN vouchers v ON v.id = vl.voucher_id
          WHERE v.type = 'debit_note' AND v.ref = ${quoteGenerated(clientRef)}
          ORDER BY vl.account_code`,
        `SELECT (SELECT COUNT(*) FROM purchase_debit_notes WHERE client_ref = ${quoteGenerated(clientRef)}) AS notes,
                (SELECT COUNT(*) FROM purchase_return_allocations pra
                   JOIN purchase_debit_note_lines pdl ON pdl.id = pra.debit_note_line_id
                  WHERE pdl.note_ref = ${quoteGenerated(clientRef)}) AS allocations`,
      ]);
      assert.deepEqual(note, [{ stock_cost_paise: 333, cgst_paise: 30,
        sgst_paise: 30, igst_paise: 0, total_paise: 393 }]);
      assert.deepEqual(lot, [{ qty_remaining: 2, cost_remaining_paise: 667 }]);
      assert.deepEqual(line, [{ returnable_qty: 2, stock_cost_returnable_paise: 667 }]);
      assert.deepEqual(journal, [
        { account_code: '1200', debit_paise: 0, credit_paise: 333 },
        { account_code: '1300', debit_paise: 0, credit_paise: 30 },
        { account_code: '1310', debit_paise: 0, credit_paise: 30 },
        { account_code: '2000', debit_paise: 393, credit_paise: 0 },
      ]);
      assert.deepEqual(counts, [{ notes: 1, allocations: 1 }]);
      assert.deepEqual(await requestJson('/debit-notes', 200, { method: 'POST', admin: true, body }), {
        ok: true, duplicate: true, debit_note_no: result.debit_note_no,
      });
      await assertBooksBalance();
    });
  });
});
