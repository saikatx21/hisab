import test from 'node:test';
import assert from 'node:assert/strict';
import { replayLocalSaleCalculation } from '../src/local-verification.js';

const source = () => ({
  source: 'android',
  items: [{
    id: 'tea-1', name: 'Tea', kind: 'good', tax_code: '0902', unit: 'PCS',
    gst_rate_bps: 1800, price_mode: 'inclusive', qty: 1, price: 11800,
    discount_paise: 100,
  }],
  invoice_discount_paise: 200,
  registration: 'regular',
  seller_state_code: '19',
  party_id: 7,
  party_name: 'Corner Shop',
  place_of_supply: '27',
  payment_mode: 'split',
  payments: [
    { payment_mode: 'cash', amount_paise: 5000 },
    { payment_mode: 'credit', amount_paise: 6400 },
  ],
  round_off_enabled: true,
  document_details: {},
});

const calculation = () => ({
  registration: 'regular',
  place_of_supply: '27',
  total_paise: 11400,
  goods_taxable_paise: 9700,
  service_taxable_paise: 0,
  cgst_paise: 0,
  sgst_paise: 0,
  igst_paise: 1746,
  round_off_paise: -46,
  lines: [{
    product_id: 'tea-1', kind: 'good', quantity_milli: 1000,
    taxable_paise: 9700, cgst_paise: 0, sgst_paise: 0, igst_paise: 1746,
  }],
});

test('replays Worker GST, invoice discount, split settlement and rounding from local source JSON', () => {
  const result = replayLocalSaleCalculation(JSON.stringify(source()), JSON.stringify(calculation()));

  assert.equal(result.matches, true);
  assert.deepEqual(result.mismatches, []);
  assert.equal(result.recalculated.total_paise, 11400);
  assert.equal(result.recalculated.igst_paise, 1746);
});

test('reports a calculation mismatch without mutating input snapshots', () => {
  const src = source();
  const expected = calculation();
  expected.lines[0].igst_paise += 1;
  const beforeSource = JSON.stringify(src);
  const beforeExpected = JSON.stringify(expected);

  const result = replayLocalSaleCalculation(JSON.stringify(src), JSON.stringify(expected));

  assert.equal(result.matches, false);
  assert.ok(result.mismatches.includes('lines[0].igst_paise'));
  assert.equal(JSON.stringify(src), beforeSource);
  assert.equal(JSON.stringify(expected), beforeExpected);
});

test('uses seller state for GST when place of supply is absent while retaining null snapshot value', () => {
  const src = source();
  delete src.place_of_supply;
  const expected = calculation();
  expected.place_of_supply = null;
  expected.cgst_paise = 873;
  expected.sgst_paise = 873;
  expected.igst_paise = 0;
  expected.lines[0].cgst_paise = 873;
  expected.lines[0].sgst_paise = 873;
  expected.lines[0].igst_paise = 0;

  const result = replayLocalSaleCalculation(JSON.stringify(src), JSON.stringify(expected));

  assert.equal(result.matches, true);
  assert.equal(result.recalculated.place_of_supply, null);
  assert.equal(result.recalculated.igst_paise, 0);
});

test('replays promotion tax on paid quantity and FIFO quantity on paid plus free units', () => {
  const src = source();
  src.items = [{ ...src.items[0], qty: 1, free_qty: 1, discount_paise: 0 }];
  src.invoice_discount_paise = 0;
  src.place_of_supply = '19';
  const expected = {
    ...calculation(),
    place_of_supply: '19',
    total_paise: 11_800,
    goods_taxable_paise: 10_000,
    cgst_paise: 900,
    sgst_paise: 900,
    igst_paise: 0,
    round_off_paise: 0,
    lines: [{
      product_id: 'tea-1', kind: 'good', quantity_milli: 2_000,
      taxable_paise: 10_000, cgst_paise: 900, sgst_paise: 900, igst_paise: 0,
    }],
  };

  const result = replayLocalSaleCalculation(JSON.stringify(src), JSON.stringify(expected));

  assert.equal(result.matches, true);
  assert.equal(result.recalculated.total_paise, 11_800);
  assert.equal(result.recalculated.lines[0].quantity_milli, 2_000);
});

test('rejects malformed promotional free quantity in local sale snapshots', () => {
  const src = source();
  src.items[0].free_qty = -1;
  assert.throws(() => replayLocalSaleCalculation(JSON.stringify(src), JSON.stringify(calculation())));
});

test('rejects invalid or ambiguous source snapshots', () => {
  const duplicatePayments = source();
  duplicatePayments.payments.push({ payment_mode: 'cash', amount_paise: 1 });
  assert.throws(() => replayLocalSaleCalculation(JSON.stringify(duplicatePayments), JSON.stringify(calculation())));

  const invalidRounding = source();
  delete invalidRounding.round_off_enabled;
  assert.throws(() => replayLocalSaleCalculation(JSON.stringify(invalidRounding), JSON.stringify(calculation())));
});
