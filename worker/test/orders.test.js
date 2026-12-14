import test from 'node:test';
import assert from 'node:assert/strict';
import { InvalidOrder, normalizeOrderDraft } from '../src/orders.js';

test('order draft uses fixed milli-quantity and shared half-up paise rounding', () => {
  const order = normalizeOrderDraft({
    order_type: 'sale',
    order_date: '2026-12-07',
    party_id: 7,
    client_ref: 'sale-order-1',
    lines: [
      { product_id: 'item-1', quantity: '1.333', unit_price_paise: 101 },
      { product_id: 'item-2', quantity: '1.2', unit_price_paise: 250 },
    ],
  });
  assert.equal(order.totalPaise, 435);
  assert.deepEqual(order.lines.map(line => [line.quantityMilli, line.lineTotalPaise]), [
    [1333, 135], [1200, 300],
  ]);
});

test('order draft rejects invalid type, date, party, empty lines and unsafe amounts', () => {
  const base = {
    order_type: 'sale', order_date: '2026-12-07', party_id: 7, client_ref: 'ref-1',
    lines: [{ product_id: 'item-1', quantity: '1', unit_price_paise: 100 }],
  };
  for (const draft of [
    { ...base, order_type: 'quote' },
    { ...base, order_date: '2026-02-30' },
    { ...base, party_id: 0 },
    { ...base, lines: [] },
    { ...base, lines: [{ ...base.lines[0], quantity: '0' }] },
    { ...base, lines: [{ ...base.lines[0], quantity: '2', unit_price_paise: Number.MAX_SAFE_INTEGER }] },
  ]) assert.throws(() => normalizeOrderDraft(draft), InvalidOrder);
});

test('estimate and proforma drafts remain sale-side non-posting document kinds', () => {
  const base = {
    order_type: 'sale', order_date: '2026-12-07', party_id: 7, client_ref: 'doc-1',
    lines: [{ product_id: 'item-1', quantity: '1.25', unit_price_paise: 100 }],
  };
  for (const documentKind of ['estimate', 'proforma_invoice']) {
    const draft = normalizeOrderDraft({ ...base, document_kind: documentKind });
    assert.equal(draft.orderType, 'sale');
    assert.equal(draft.documentKind, documentKind);
    assert.equal(draft.totalPaise, 125);
  }
  assert.throws(() => normalizeOrderDraft({ ...base, document_kind: 'delivery_challan' }), InvalidOrder);
  assert.throws(() => normalizeOrderDraft({ ...base, order_type: 'purchase', document_kind: 'estimate' }), InvalidOrder);
});
